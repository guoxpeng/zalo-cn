package com.translationandroid.compat;

import com.translationcore.engine.TranslationEngine;
import com.translationcore.port.AttemptContext;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;

/** Instruments legacy FreeTranslateClient sockets so deadline cancellation closes active connections. */
public final class LegacySocketHooks {
  private LegacySocketHooks() {}

  public static URLConnection openConnection(URL url) throws IOException {
    AttemptContext attempt = TranslationEngine.currentAttempt();
    if (attempt != null && attempt.cancelled()) {
      throw new IOException("cancelled");
    }
    URLConnection conn = url.openConnection();
    if (attempt != null && conn instanceof HttpURLConnection) {
      attempt.onCancel(((HttpURLConnection) conn)::disconnect);
      attempt.event("socket_" + url.getHost());
    }
    return conn;
  }

  public static void setConnectTimeout(URLConnection conn, int original) {
    AttemptContext attempt = TranslationEngine.currentAttempt();
    conn.setConnectTimeout(
        attempt == null ? original : (int) Math.max(1L, Math.min(2500L, attempt.remainingMs())));
  }

  public static void setReadTimeout(URLConnection conn, int original) {
    AttemptContext attempt = TranslationEngine.currentAttempt();
    conn.setReadTimeout(
        attempt == null ? original : (int) Math.max(1L, Math.min(2800L, attempt.remainingMs())));
  }
}
