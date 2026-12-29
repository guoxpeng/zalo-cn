package com.translationandroid.provider;

import com.translationandroid.http.BoundedReader;
import com.translationcore.policy.RoutePolicy;
import com.translationcore.port.AttemptContext;
import com.translationcore.port.AttemptFailure;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Unified free-engine HTTP client migrating legacy FreeTranslateClient providers
 * (bing, mymemory, google, google2) with bounded reads, real cancellation, standard TLS
 * verification and fine-grained error codes.
 */
public final class FreeProviderClient {
  public static final int MAX_RESPONSE_CHARS = 200_000;
  private static final int CONNECT_TIMEOUT_CAP_MS = 2500;
  private static final int READ_TIMEOUT_CAP_MS = 2800;
  private static final String UA =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
  private static final Pattern BING_IG = Pattern.compile("\"IG\"\\s*:\\s*\"([0-9A-Fa-f]+)\"");

  /** Injectable endpoints used strictly by local protocol-fixture tests. */
  public static final class Endpoints {
    public static final Endpoints PRODUCTION = new Endpoints(
        "https://www.bing.com",
        "https://api.mymemory.translated.net",
        "https://translate.googleapis.com",
        "https://clients5.google.com");

    public final String bingBase;
    public final String myMemoryBase;
    public final String googleBase;
    public final String google2Base;

    public Endpoints(String bingBase, String myMemoryBase, String googleBase, String google2Base) {
      this.bingBase = trimTrailingSlash(bingBase);
      this.myMemoryBase = trimTrailingSlash(myMemoryBase);
      this.googleBase = trimTrailingSlash(googleBase);
      this.google2Base = trimTrailingSlash(google2Base);
    }

    private static String trimTrailingSlash(String url) {
      return url == null ? "" : url.replaceAll("/+$", "");
    }
  }

  private FreeProviderClient() {}

  public static String translate(
      String engine, String text, String from, String to, AttemptContext attempt) throws Exception {
    return translate(engine, text, from, to, attempt, Endpoints.PRODUCTION);
  }

  public static String translate(
      String engine,
      String text,
      String from,
      String to,
      AttemptContext attempt,
      Endpoints endpoints) throws Exception {
    attempt.check();
    if (engine == null || text == null || text.trim().isEmpty()) {
      throw new AttemptFailure("invalid_request", true);
    }
    Endpoints target = endpoints == null ? Endpoints.PRODUCTION : endpoints;
    switch (engine) {
      case "bing":
        return bing(text, from, to, attempt, target.bingBase);
      case "mymemory":
        return myMemory(text, from, to, attempt, target.myMemoryBase);
      case "google":
        return google(text, from, to, false, attempt, target.googleBase);
      case "google2":
        return google(text, from, to, true, attempt, target.google2Base);
      default:
        throw new AttemptFailure("unsupported_engine", true);
    }
  }

  private static String bing(
      String text, String from, String to, AttemptContext attempt, String baseUrl) throws Exception {
    List<String> cookies = new ArrayList<>();
    String igToken;
    HttpURLConnection pageConn = open(new URL(baseUrl + "/translator"), attempt);
    try {
      pageConn.setRequestProperty("User-Agent", UA);
      attempt.event("socket_" + pageConn.getURL().getHost());
      int status = pageConn.getResponseCode();
      attempt.receivedResponse();
      if (status < 200 || status >= 300) {
        throw classifyHttp(status);
      }
      for (java.util.Map.Entry<String, List<String>> header : pageConn.getHeaderFields().entrySet()) {
        if (header.getKey() != null && "Set-Cookie".equalsIgnoreCase(header.getKey()) && header.getValue() != null) {
          for (String cookie : header.getValue()) {
            int semi = cookie.indexOf(';');
            cookies.add(semi >= 0 ? cookie.substring(0, semi) : cookie);
          }
        }
      }
      String html = readStreamBounded(pageConn.getInputStream());
      Matcher matcher = BING_IG.matcher(html);
      igToken = matcher.find() ? matcher.group(1) : null;
    } catch (Exception e) {
      throw translateIoFailure(e);
    } finally {
      pageConn.disconnect();
    }
    if (igToken == null || igToken.isEmpty()) {
      throw new AttemptFailure("missing_token", false);
    }
    attempt.check();
    String url = baseUrl
        + "/ttranslatev3?fromLang=" + URLEncoder.encode(normBing(from), "UTF-8")
        + "&to=" + URLEncoder.encode(normBing(to), "UTF-8")
        + "&IG=" + URLEncoder.encode(igToken, "UTF-8");
    HttpURLConnection postConn = open(new URL(url), attempt);
    try {
      postConn.setRequestMethod("POST");
      postConn.setDoOutput(true);
      postConn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
      postConn.setRequestProperty("User-Agent", UA);
      postConn.setRequestProperty("Referer", baseUrl + "/translator");
      if (!cookies.isEmpty()) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cookies.size(); i++) {
          if (i > 0) sb.append("; ");
          sb.append(cookies.get(i));
        }
        postConn.setRequestProperty("Cookie", sb.toString());
      }
      byte[] body = ("text=" + URLEncoder.encode(text, "UTF-8")).getBytes(StandardCharsets.UTF_8);
      postConn.setFixedLengthStreamingMode(body.length);
      try (OutputStream out = postConn.getOutputStream()) {
        out.write(body);
      }
      int status = postConn.getResponseCode();
      attempt.receivedResponse();
      if (status < 200 || status >= 300) {
        throw classifyHttp(status);
      }
      String raw = readStreamBounded(postConn.getInputStream());
      JSONObject first = new JSONArray(raw).optJSONObject(0);
      if (first == null) {
        throw new AttemptFailure("empty", false);
      }
      JSONArray translations = first.optJSONArray("translations");
      if (translations == null || translations.length() == 0) {
        throw new AttemptFailure("empty", false);
      }
      JSONObject item = translations.optJSONObject(0);
      String answer = item == null ? "" : item.optString("text", "").trim();
      if (answer.isEmpty()) {
        throw new AttemptFailure("empty", false);
      }
      attempt.firstText();
      return answer;
    } catch (Exception e) {
      throw translateIoFailure(e);
    } finally {
      postConn.disconnect();
    }
  }

  private static String myMemory(
      String text, String from, String to, AttemptContext attempt, String baseUrl) throws Exception {
    if (text.getBytes(StandardCharsets.UTF_8).length > RoutePolicy.MYMEMORY_MAX_UTF8_BYTES) {
      throw new AttemptFailure("text_too_long", false);
    }
    String sourceLang = (from == null || from.isEmpty() || "auto".equals(from)) ? guessLang(text, to) : from;
    String url = baseUrl
        + "/get?q=" + URLEncoder.encode(text, "UTF-8")
        + "&langpair=" + URLEncoder.encode(sourceLang + "|" + to, "UTF-8");
    String raw = httpGet(url, attempt);
    JSONObject json = new JSONObject(raw);
    int responseStatus = json.optInt("responseStatus", 0);
    if (responseStatus == 429) {
      throw new AttemptFailure("http_429", false);
    }
    if (responseStatus != 200) {
      throw new AttemptFailure("api_error", false);
    }
    JSONObject data = json.optJSONObject("responseData");
    if (data == null) {
      throw new AttemptFailure("empty", false);
    }
    String answer = data.optString("translatedText", "").trim();
    if (answer.isEmpty()) {
      throw new AttemptFailure("empty", false);
    }
    attempt.firstText();
    return answer;
  }

  private static String google(
      String text, String from, String to, boolean v2, AttemptContext attempt, String baseUrl)
      throws Exception {
    String path = v2 ? "/translate_a/t" : "/translate_a/single";
    String client = v2 ? "dict-chrome-ex" : "gtx";
    String url = baseUrl + path
        + "?client=" + client
        + "&sl=" + URLEncoder.encode(normGoogle(from), "UTF-8")
        + "&tl=" + URLEncoder.encode(normGoogle(to), "UTF-8")
        + "&dt=t&q=" + URLEncoder.encode(text, "UTF-8");
    String raw = httpGet(url, attempt);
    JSONArray arr = new JSONArray(raw);
    StringBuilder sb = new StringBuilder();
    if (v2) {
      for (int i = 0; i < arr.length(); i++) {
        Object item = arr.opt(i);
        if (item instanceof String) {
          sb.append((String) item);
        } else if (item instanceof JSONArray) {
          JSONArray nested = (JSONArray) item;
          if (nested.length() > 0 && nested.opt(0) instanceof String) {
            sb.append(nested.optString(0));
          }
        }
      }
    } else {
      JSONArray segments = arr.optJSONArray(0);
      if (segments == null) {
        throw new AttemptFailure("empty", false);
      }
      for (int i = 0; i < segments.length(); i++) {
        JSONArray seg = segments.optJSONArray(i);
        if (seg != null && seg.length() > 0) {
          sb.append(seg.optString(0));
        }
      }
    }
    String answer = sb.toString().trim();
    if (answer.isEmpty()) {
      throw new AttemptFailure("empty", false);
    }
    attempt.firstText();
    return answer;
  }

  private static String httpGet(String url, AttemptContext attempt) throws Exception {
    HttpURLConnection conn = open(new URL(url), attempt);
    boolean eof = false;
    try {
      conn.setRequestProperty("User-Agent", UA);
      attempt.event("socket_" + conn.getURL().getHost());
      int status = conn.getResponseCode();
      attempt.receivedResponse();
      if (status < 200 || status >= 300) {
        throw classifyHttp(status);
      }
      String text = readStreamBounded(conn.getInputStream());
      eof = true;
      return text;
    } catch (Exception e) {
      throw translateIoFailure(e);
    } finally {
      if (!eof) {
        conn.disconnect();
      }
    }
  }

  private static HttpURLConnection open(URL url, AttemptContext attempt) throws Exception {
    attempt.check();
    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
    attempt.onCancel(conn::disconnect);
    conn.setInstanceFollowRedirects(false);
    conn.setUseCaches(false);
    conn.setConnectTimeout((int) Math.max(1L, Math.min(CONNECT_TIMEOUT_CAP_MS, attempt.remainingMs())));
    conn.setReadTimeout((int) Math.max(1L, Math.min(READ_TIMEOUT_CAP_MS, attempt.remainingMs())));
    return conn;
  }

  private static String readStreamBounded(InputStream stream) throws Exception {
    if (stream == null) {
      return "";
    }
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      return BoundedReader.readBoundedText(reader, MAX_RESPONSE_CHARS);
    }
  }

  private static AttemptFailure classifyHttp(int status) {
    // Free engines are always fallbacks; do not abort the whole request on HTTP 429/4xx/5xx here.
    return new AttemptFailure("http_" + status, false);
  }

  public static boolean isCertificateFailure(Throwable error) {
    Throwable cur = error;
    int depth = 0;
    while (cur != null && depth++ < 8) {
      if (cur instanceof SSLPeerUnverifiedException
          || cur instanceof CertificateException
          || cur instanceof CertPathValidatorException) {
        return true;
      }
      cur = cur.getCause();
    }
    return false;
  }

  private static Exception translateIoFailure(Exception e) {
    if (e instanceof AttemptFailure) {
      return e;
    }
    if (e instanceof SocketTimeoutException) {
      return new AttemptFailure("network_timeout", false);
    }
    if (e instanceof UnknownHostException) {
      return new AttemptFailure("dns", false);
    }
    if (e instanceof SSLPeerUnverifiedException) {
      return new AttemptFailure("tls_certificate", true);
    }
    if (e instanceof SSLHandshakeException) {
      return isCertificateFailure(e)
          ? new AttemptFailure("tls_certificate", true)
          : new AttemptFailure("tls_handshake_transient", false);
    }
    if (e instanceof MalformedURLException) {
      return new AttemptFailure("invalid_endpoint", true);
    }
    return e;
  }

  private static String normBing(String code) {
    if (code == null || code.isEmpty()) return "auto";
    return "zh".equals(code) ? "zh-Hans" : code;
  }

  private static String normGoogle(String code) {
    return (code == null || code.isEmpty()) ? "auto" : code;
  }

  private static String guessLang(String text, String target) {
    boolean ascii = true;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c >= 0x4E00 && c <= 0x9FFF) {
        return "zh-CN";
      }
      if (c > 127) ascii = false;
    }
    // MyMemory cannot auto-detect. The old unconditional vi guess sent invalid vi|vi
    // requests for ordinary English input. Keep the VI->ZH default, use EN for
    // ambiguous ASCII input when translating TO Vietnamese.
    if (ascii && "vi".equalsIgnoreCase(target)) return "en";
    return "vi";
  }
}
