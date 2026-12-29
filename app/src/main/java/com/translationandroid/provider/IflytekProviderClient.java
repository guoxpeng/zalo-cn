package com.translationandroid.provider;

import android.content.Context;
import android.content.Intent;
import com.translationcore.port.AttemptContext;
import com.translationcore.port.AttemptFailure;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.UUID;
import org.json.JSONObject;

/**
 * Client for the com.eta.iflytekapi bridge module installed on the device.
 *
 * Uses a local loopback TCP socket on 127.0.0.1:18765 hosted by the bridge
 * inside com.iflytek.translateapp.
 *
 * Self-contained (no compile-time dependency on com.eta.iflytekapi) so both Zalo
 * and WeixinFY enhancement modules can ship the same dex without classloader conflicts.
 */
public final class IflytekProviderClient {
  public static final String TARGET_PKG = "com.iflytek.translateapp";
  public static final String DEFAULT_ENDPOINT = "127.0.0.1:18765";
  private static final String LOCAL_HOST = "127.0.0.1";
  private static final int LOCAL_PORT = 18765;

  private static final java.util.ArrayDeque<PooledConn> IDLE_POOL = new java.util.ArrayDeque<>();
  private static final int MAX_IDLE_CONNS = 4;
  private static final long IDLE_MAX_MS = 20000L;
  private static final int ACK_TIMEOUT_MS = 1200;
  private static volatile long lastLaunchAt = 0L;

  private static final class PooledConn {
    final Socket sock;
    final BufferedReader in;
    final BufferedWriter out;
    final String key;
    final long lastUsedAt;
    PooledConn(Socket sock, BufferedReader in, BufferedWriter out, String key) {
      this.sock = sock;
      this.in = in;
      this.out = out;
      this.key = key;
      this.lastUsedAt = System.currentTimeMillis();
    }
  }

  private static PooledConn acquireConn(String host, int port) throws Exception {
    String key = host + ":" + port;
    long now = System.currentTimeMillis();
    synchronized (IDLE_POOL) {
      while (!IDLE_POOL.isEmpty()) {
        PooledConn c = IDLE_POOL.pollFirst();
        if (c == null) continue;
        if (!key.equals(c.key) || c.sock.isClosed() || !c.sock.isConnected() || now - c.lastUsedAt > IDLE_MAX_MS) {
          closeQuiet(c.sock);
          continue;
        }
        return c;
      }
    }
    Socket sock = new Socket();
    sock.connect(new InetSocketAddress(host, port), 400);
    sock.setTcpNoDelay(true);
    BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"));
    BufferedWriter out = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), "UTF-8"));
    return new PooledConn(sock, in, out, key);
  }

  private static void releaseConn(PooledConn c) {
    if (c == null || c.sock.isClosed()) return;
    synchronized (IDLE_POOL) {
      if (IDLE_POOL.size() < MAX_IDLE_CONNS) {
        IDLE_POOL.offerFirst(new PooledConn(c.sock, c.in, c.out, c.key));
        return;
      }
    }
    closeQuiet(c.sock);
  }

  private static void closeQuiet(Socket s) {
    if (s != null) {
      try { s.close(); } catch (Throwable ignored) {}
    }
  }

  private IflytekProviderClient() {}

  /** Queries bridge health via {"cmd":"status"}. Returns formatted summary or null if offline. */
  public static String queryStatus(String endpoint) {
    Socket sock = null;
    try {
      String[] target = parseEndpoint(endpoint);
      sock = new Socket();
      sock.connect(new InetSocketAddress(target[0], Integer.parseInt(target[1])), 400);
      sock.setSoTimeout(700);
      sock.setTcpNoDelay(true);
      BufferedWriter out = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), "UTF-8"));
      BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"));
      JSONObject req = new JSONObject();
      req.put("cmd", "status");
      req.put("id", "status");
      out.write(req.toString());
      out.write('\n');
      out.flush();
      String line = in.readLine();
      if (line == null || line.trim().isEmpty()) return null;
      JSONObject msg = new JSONObject(line);
      if (!msg.optBoolean("online", false)) return null;
      String ver = msg.optString("version", "");
      boolean parallel = msg.optBoolean("parallel", false);
      String active = msg.optString("active_host", "");
      long pRtt = msg.optLong("primary_rtt_ms", -1L);
      long bRtt = msg.optLong("backup_rtt_ms", -1L);
      int cache = msg.optInt("cache_size", 0);
      StringBuilder sb = new StringBuilder("在线");
      if (!ver.isEmpty()) sb.append(" v").append(ver);
      sb.append(parallel ? " · 并行" : " · 串行");
      if (!active.isEmpty()) sb.append(" · 节点:").append(active);
      if (pRtt > 0L || bRtt > 0L) {
        sb.append(" (主").append(pRtt > 0L ? pRtt + "ms" : "-")
          .append("/备").append(bRtt > 0L ? bRtt + "ms" : "-").append(')');
      }
      sb.append(" · 缓存").append(cache).append("条");
      return sb.toString();
    } catch (Throwable ignored) {
      return null;
    } finally {
      closeQuiet(sock);
    }
  }

  /**
   * Only when the user explicitly selects engine="iflytek", probe the local bridge once
   * on a background thread and launch com.iflytek.translateapp if it is not running.
   * Any other engine is a strict no-op (never opens iFlytek).
   */
  public static void ensureHostIfSelected(Context ctx, String engine, String endpoint) {
    if (ctx == null || !"iflytek".equals(engine)) {
      return;
    }
    final Context app = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
    final String ep = endpoint;
    Thread t = new Thread(new Runnable() {
      @Override
      public void run() {
        Socket sock = null;
        try {
          String[] target = parseEndpoint(ep);
          sock = new Socket();
          sock.connect(new InetSocketAddress(target[0], Integer.parseInt(target[1])), 300);
          // Already listening; do not open or steal focus.
        } catch (java.net.ConnectException refused) {
          long now = System.currentTimeMillis();
          if (lastLaunchAt == 0L || now - lastLaunchAt > 60000L) {
            lastLaunchAt = now;
            launchHost(app);
          }
        } catch (Throwable ignored) {
          // Non-refusal error: never force-open the host app.
        } finally {
          closeQuiet(sock);
        }
      }
    }, "iflytek-ensure-host");
    t.setDaemon(true);
    t.start();
  }

  /** Blocking translation call; intended to run on a translation worker thread. */
  public static String translate(Context ctx, String endpoint, String text, String from, String to, AttemptContext attempt)
      throws Exception {
    return translate(ctx, endpoint, text, from, to, attempt, true);
  }

  /** Blocking translation call with explicit allowLaunch gate (true only when user selected iflytek). */
  public static String translate(Context ctx, String endpoint, String text, String from, String to, AttemptContext attempt, boolean allowLaunch)
      throws Exception {
    attempt.check();
    if (ctx == null || text == null || text.trim().isEmpty()) {
      throw new AttemptFailure("invalid_request", true);
    }
    Context app = ctx.getApplicationContext();
    if (app == null) app = ctx;
    String[] target = parseEndpoint(endpoint);
    String id = UUID.randomUUID().toString();
    String src = from == null ? "auto" : from;
    String dst = to == null ? "en-US" : to;
    long budget = Math.min(15000L, Math.max(500L, attempt.remainingMs()));
    long start = System.currentTimeMillis();
    boolean longText = text.length() > 800;

    String[] result = null;
    boolean everConnected = false;
    boolean launchedOnConnect = false;
    int connectRetries = 0;
    long connectWaitDeadline = start + Math.min(4500L, budget);
    for (int tries = 0; tries < 18; tries++) {
      attempt.check();
      long left = budget - (System.currentTimeMillis() - start);
      if (left <= 0) break;
      try {
        long requestTimeout = tries == 0
            ? Math.min(longText ? 8000L : 4000L, left)
            : Math.min(14000L, left);
        result = callTcp(target[0], Integer.parseInt(target[1]), id, text, src, dst, requestTimeout, attempt);
        everConnected = true;
        if (result[0] == null && "host_initializing".equals(result[1]) && tries < 6) {
          attempt.event("iflytek_init_retry");
          try { Thread.sleep(250L); } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new AttemptFailure("cancelled", true);
          }
          continue;
        }
        break;
      } catch (java.net.ConnectException e) {
        // 仅在当前明确选中讯飞翻译（allowLaunch=true）且连接被拒绝时才唤起一次宿主（60s 冷却）。
        long now = System.currentTimeMillis();
        if (allowLaunch && !launchedOnConnect && (lastLaunchAt == 0L || now - lastLaunchAt > 60000L)) {
          launchedOnConnect = true;
          lastLaunchAt = now;
          launchHost(app);
        }
        connectRetries++;
        attempt.event("iflytek_tcp_retry_" + connectRetries);
        if (System.currentTimeMillis() >= connectWaitDeadline) break;
        try { Thread.sleep(300L); } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          throw new AttemptFailure("cancelled", true);
        }
      } catch (java.net.SocketTimeoutException e) {
        everConnected = true;
        // 已成功连上 TCP 说明宿主进程存活，绝不拉起 Activity 抢焦点/弹窗；最多静默重试一次。
        if (tries == 0) {
          attempt.event("iflytek_ack_retry");
          try { Thread.sleep(120L); } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new AttemptFailure("cancelled", true);
          }
          continue;
        }
        throw new AttemptFailure("iflytek_timeout", false);
      } catch (Throwable t) {
        everConnected = true;
        throw new AttemptFailure("iflytek_exception", false);
      }
    }
    if (result != null) {
      return validate(attempt, result);
    }
    if (everConnected) {
      throw new AttemptFailure("iflytek_timeout", false);
    }
    // 非 fatal：重启或宿主不可用时立即允许 TranslationEngine 回退 Bing / MyMemory。
    throw new AttemptFailure("iflytek_unavailable", false);
  }

  private static String validate(AttemptContext attempt, String[] r) throws Exception {
    attempt.check();
    if (r[1] != null) {
      throw new AttemptFailure("iflytek_error", false);
    }
    if (r[0] == null || r[0].trim().isEmpty()) {
      throw new AttemptFailure("iflytek_empty", false);
    }
    attempt.firstText();
    attempt.event("iflytek_tcp");
    return r[0];
  }

  private static void launchHost(Context app) {
    try {
      Intent launch = app.getPackageManager().getLaunchIntentForPackage(TARGET_PKG);
      if (launch != null) {
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        app.startActivity(launch);
      }
    } catch (Throwable ignored) {
    }
  }

  /** Accepts host:port or tcp://host:port. Only loopback is allowed for this local bridge. */
  private static String[] parseEndpoint(String endpoint) throws AttemptFailure {
    String value = endpoint == null ? "" : endpoint.trim();
    if (value.isEmpty()) value = DEFAULT_ENDPOINT;
    if (value.startsWith("tcp://")) value = value.substring(6);
    if (value.endsWith("/")) value = substringBeforeSlash(value);
    int colon = value.lastIndexOf(':');
    if (colon <= 0 || value.indexOf(':') != colon) {
      throw new AttemptFailure("iflytek_invalid_endpoint", true);
    }
    String host = value.substring(0, colon);
    int port;
    try {
      port = Integer.parseInt(value.substring(colon + 1));
    } catch (NumberFormatException e) {
      throw new AttemptFailure("iflytek_invalid_endpoint", true);
    }
    if (!("127.0.0.1".equals(host) || "localhost".equals(host)) || port < 1 || port > 65535) {
      throw new AttemptFailure("iflytek_invalid_endpoint", true);
    }
    return new String[] {LOCAL_HOST, String.valueOf(port)};
  }

  private static String substringBeforeSlash(String value) {
    int slash = value.indexOf('/');
    return slash < 0 ? value : value.substring(0, slash);
  }

  private static String[] callTcp(String host, int port, String id, String text, String from, String to, long timeoutMs, AttemptContext attempt)
      throws Exception {
    PooledConn conn = null;
    boolean reusable = false;
    try {
      conn = acquireConn(host, port);
      final Socket activeSock = conn.sock;
      attempt.onCancel(new Runnable() {
        @Override public void run() { closeQuiet(activeSock); }
      });
      // 先用 250ms 等待快速 ACK，若服务端线程被系统冻结/节流可立即唤醒，避免干等 4s。
      activeSock.setSoTimeout(ACK_TIMEOUT_MS);
      JSONObject req = new JSONObject();
      req.put("id", id);
      req.put("text", text);
      req.put("from", from);
      req.put("to", to);
      req.put("ack", true);
      String line;
      boolean fromPool = false;
      try {
        fromPool = true;
        conn.out.write(req.toString());
        conn.out.write('\n');
        conn.out.flush();
        line = conn.in.readLine();
      } catch (java.net.SocketTimeoutException timeout) {
        // 250ms 快速 ACK 超时交由外层唤起宿主处理，不在此处盲目重发。
        throw timeout;
      } catch (java.io.IOException stale) {
        // 宿主管进程重启/回收后，池中旧连接可能抛 Connection reset，重开一次新连接。
        closeQuiet(activeSock);
        conn = acquireConn(host, port);
        final Socket retrySock = conn.sock;
        attempt.onCancel(new Runnable() {
          @Override public void run() { closeQuiet(retrySock); }
        });
        retrySock.setSoTimeout(ACK_TIMEOUT_MS);
        conn.out.write(req.toString());
        conn.out.write('\n');
        conn.out.flush();
        line = conn.in.readLine();
      }
      if (line == null && fromPool) {
        // 复用连接可能刚被对端空闲关闭，重开一次新连接
        closeQuiet(conn.sock);
        conn = acquireConn(host, port);
        final Socket retrySock = conn.sock;
        attempt.onCancel(new Runnable() {
          @Override public void run() { closeQuiet(retrySock); }
        });
        retrySock.setSoTimeout(ACK_TIMEOUT_MS);
        conn.out.write(req.toString());
        conn.out.write('\n');
        conn.out.flush();
        line = conn.in.readLine();
      }
      if (line == null) throw new AttemptFailure("iflytek_no_response", false);
      JSONObject msg = new JSONObject(line);
      if (msg.optBoolean("ack", false)) {
        // 服务端已存活并开始处理，切到完整等待超时读取真实译文。
        conn.sock.setSoTimeout((int) Math.max(1000L, Math.min(timeoutMs, 16000L)));
        String respLine = conn.in.readLine();
        if (respLine == null) throw new AttemptFailure("iflytek_no_response", false);
        msg = new JSONObject(respLine);
      }
      reusable = true;
      attempt.event("iflytek_elapsed_" + msg.optLong("elapsed_ms", 0L) + "ms");
      return new String[] {
          msg.isNull("result") ? null : msg.getString("result"),
          msg.isNull("error") ? null : msg.getString("error")
      };
    } finally {
      if (reusable) {
        releaseConn(conn);
      } else if (conn != null) {
        closeQuiet(conn.sock);
      }
    }
  }
}
