package com.translationandroid.http;

import com.translationandroid.provider.FreeProviderClient;
import com.translationcore.policy.RoutePolicy;
import com.translationcore.port.AttemptContext;
import com.translationcore.port.AttemptFailure;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * OpenAI-compatible HTTP/SSE transport with standard TLS verification.
 * Preserves the exact 2026-12-28 baseline semantics: no hard-coded IPs, no trust-all TLS.
 */
public final class OpenAiCompatibleHttp {
  @FunctionalInterface
  public interface ProgressListener {
    void onText(String text);
  }

  public static final class Spec {
    public final String base;
    public final String key;
    public final String model;
    public final String prompt;
    public final String text;
    public final String from;
    public final String to;
    public final String context;
    public final boolean stream;

    public Spec(
        String base,
        String key,
        String model,
        String prompt,
        String text,
        String from,
        String to,
        String context,
        boolean stream) {
      this.base = nonNull(base);
      this.key = nonNull(key);
      this.model = nonNull(model);
      this.prompt = nonNull(prompt);
      this.text = nonNull(text);
      this.from = nonNull(from);
      this.to = nonNull(to);
      this.context = nonNull(context);
      this.stream = stream;
    }

    public Spec withStream(boolean value) {
      return new Spec(base, key, model, prompt, text, from, to, context, value);
    }

    public Spec testingTransport() {
      return freeBilibili() && text.length() <= RoutePolicy.LONG_TEXT_CHAR_THRESHOLD
          ? withStream(false)
          : this;
    }

    public String host() {
      try {
        return endpoint().getHost();
      } catch (Exception e) {
        return "invalid";
      }
    }

    public boolean freeBilibili() {
      try {
        URL u = endpoint();
        return key.isEmpty()
            && "https".equals(u.getProtocol())
            && "index-translate.bilibili.com".equalsIgnoreCase(u.getHost())
            && (u.getPort() == -1 || u.getPort() == 443)
            && "/v1/chat/completions".equals(u.getPath())
            && u.getQuery() == null
            && u.getRef() == null;
      } catch (Exception e) {
        return false;
      }
    }

    public URL endpoint() throws MalformedURLException {
      String url = base.replaceAll("/+$", "");
      if (!url.endsWith("/chat/completions")) {
        url += "/chat/completions";
      }
      URL parsed = new URL(url);
      if (!"https".equals(parsed.getProtocol()) && !"http".equals(parsed.getProtocol())) {
        throw new MalformedURLException("scheme");
      }
      if (parsed.getUserInfo() != null || parsed.getHost().isEmpty()) {
        throw new MalformedURLException("invalid_endpoint");
      }
      return parsed;
    }
  }

  private OpenAiCompatibleHttp() {}

  private static String nonNull(String value) {
    return value == null ? "" : value;
  }

  public static byte[] payload(Spec s) throws Exception {
    String instructions =
        ("auto".equals(s.from) || s.from.isEmpty()
                ? "自动识别用户消息的语言，"
                : "把用户给出的" + s.from + "翻译成目标语言，")
            + "目标语言为" + s.to + "。只输出完整译文，不要解释、引号或额外内容；保持人名、地名、品牌和原有语气。";
    if (!s.prompt.trim().isEmpty()) {
      instructions += "\n补充术语与风格要求（不得改变目标语言）：\n"
          + s.prompt.trim()
          + "\n最终要求：只使用" + s.to + "输出译文。";
    }
    String content = s.context.isEmpty()
        ? ""
        : "会话上下文（只供消歧，不翻译）：\n" + s.context + "\n\n";
    content += "待翻译：\n" + s.text;
    JSONObject data = new JSONObject()
        .put("model", s.model)
        .put("temperature", 0.3)
        .put("stream", s.stream)
        .put("messages", new JSONArray()
            .put(new JSONObject().put("role", "system").put("content", instructions))
            .put(new JSONObject().put("role", "user").put("content", content)));
    return data.toString().getBytes(StandardCharsets.UTF_8);
  }

  public static String translate(Spec spec, AttemptContext attempt, ProgressListener progress)
      throws Exception {
    attempt.check();
    byte[] payload = payload(spec);
    HttpURLConnection conn = (HttpURLConnection) spec.endpoint().openConnection();
    attempt.onCancel(conn::disconnect);
    boolean eof = false;
    try {
      boolean longText = spec.text.length() > RoutePolicy.LONG_TEXT_CHAR_THRESHOLD;
      conn.setConnectTimeout((int) Math.max(1L, Math.min(longText ? 4500L : 3000L, attempt.remainingMs())));
      conn.setReadTimeout((int) Math.max(1L, Math.min(longText ? 6500L : 4500L, attempt.remainingMs())));
      conn.setInstanceFollowRedirects(false);
      conn.setUseCaches(false);
      conn.setRequestMethod("POST");
      conn.setDoOutput(true);
      conn.setFixedLengthStreamingMode(payload.length);
      conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
      conn.setRequestProperty("Accept", spec.stream ? "text/event-stream, application/json" : "application/json");
      if (attempt.route() == 1) {
        conn.setRequestProperty("Connection", "close"); // A hedge must not reuse a suspect connection.
      }
      if (!spec.key.isEmpty()) {
        conn.setRequestProperty("Authorization", "Bearer " + spec.key);
      }
      attempt.event("connect_start");
      conn.connect();
      attempt.event("connected");
      attempt.check();
      try (OutputStream output = conn.getOutputStream()) {
        output.write(payload);
      }
      int code = conn.getResponseCode();
      attempt.receivedResponse();
      if (code < 200 || code >= 300) {
        // S3 error classification: 429 (rate limit) and 408 (timeout) are retryable/fallback-eligible;
        // 401/403 (auth) and other 4xx client errors remain fatal so paid/misconfigured calls do not race.
        boolean fatal = (code >= 300 && code < 500 && code != 408 && code != 429);
        throw new AttemptFailure("http_" + code, fatal);
      }
      try (BufferedReader reader = new BufferedReader(
          new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
        StringBuilder raw = new StringBuilder();
        StringBuilder text = new StringBuilder();
        boolean sse = false;
        boolean complete = false;
        boolean first = false;
        long lastProgress = 0L;
        String line;
        while ((line = BoundedReader.readBoundedLine(reader, 200000 - (raw.length() + text.length()))) != null) {
          attempt.check();
          if (line.startsWith("data:")) {
            sse = true;
            String data = line.substring(5).trim();
            if (data.isEmpty()) {
              continue;
            }
            if ("[DONE]".equals(data)) {
              complete = true;
              break;
            }
            JSONObject event = new JSONObject(data);
            if (event.has("error")) {
              throw new AttemptFailure("api_error", false);
            }
            JSONArray choices = event.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
              continue;
            }
            JSONObject choice = choices.optJSONObject(0);
            if (choice == null) {
              continue;
            }
            JSONObject delta = choice.optJSONObject("delta");
            if (delta == null) {
              delta = choice.optJSONObject("message");
            }
            String part = delta == null ? "" : delta.optString("content", "");
            if (part != null && !part.isEmpty() && !"null".equals(part)) {
              text.append(part);
              attempt.activity();
              if (!first) {
                attempt.firstText();
                first = true;
              }
              long now = System.nanoTime();
              if (progress != null && (lastProgress == 0L || now - lastProgress > 80_000_000L)) {
                progress.onText(text.toString());
                lastProgress = now;
              }
            }
            String reason = choice.optString("finish_reason", "");
            if (!reason.isEmpty() && !"null".equals(reason)) {
              if (!"stop".equals(reason)) {
                throw new AttemptFailure("truncated_" + reason, false);
              }
              complete = true;
              break; // Do not wait for a delayed [DONE] after a valid terminal chunk.
            }
          } else if (!line.startsWith(":") && !line.startsWith("event:") && !sse) {
            raw.append(line).append('\n');
          }
          if (raw.length() + text.length() > 200000) {
            throw new AttemptFailure("response_too_large", true);
          }
        }
        eof = line == null;
        if (sse) {
          if (!complete) {
            throw new AttemptFailure("truncated_stream", false);
          }
          if (text.toString().trim().isEmpty()) {
            throw new AttemptFailure("empty", false);
          }
          if (progress != null) {
            progress.onText(text.toString());
          }
          return text.toString().trim();
        }
        JSONObject response = new JSONObject(raw.toString());
        if (response.has("error") && !response.isNull("error")) {
          throw new AttemptFailure("api_error", false);
        }
        JSONObject choice = response.getJSONArray("choices").getJSONObject(0);
        String finish = choice.optString("finish_reason", "");
        if (!"stop".equals(finish)) {
          throw new AttemptFailure("incomplete_json", false);
        }
        String answer = choice.getJSONObject("message").optString("content", "").trim();
        if (answer.isEmpty()) {
          throw new AttemptFailure("empty", false);
        }
        attempt.firstText();
        return answer;
      }
    } catch (SocketTimeoutException e) {
      throw new AttemptFailure("network_timeout", false);
    } catch (UnknownHostException e) {
      throw new AttemptFailure("dns", false);
    } catch (javax.net.ssl.SSLPeerUnverifiedException e) {
      throw new AttemptFailure("tls_certificate", true);
    } catch (javax.net.ssl.SSLHandshakeException e) {
      throw FreeProviderClient.isCertificateFailure(e)
          ? new AttemptFailure("tls_certificate", true)
          : new AttemptFailure("tls_handshake_transient", false);
    } catch (MalformedURLException e) {
      throw new AttemptFailure("invalid_endpoint", true);
    } finally {
      if (!eof) {
        conn.disconnect(); // Reuse healthy connections only after complete consumption.
      }
    }
  }
}
