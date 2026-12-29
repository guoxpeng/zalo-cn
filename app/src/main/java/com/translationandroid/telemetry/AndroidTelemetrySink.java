package com.translationandroid.telemetry;

import android.content.Context;
import android.util.Log;
import com.translationandroid.network.AndroidNetworkMonitor;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded asynchronous metadata-only logger matching the FASTTR logcat tag and 2-file rotating log.
 * Never logs source text, translated text, conversation context or API credentials, and never blocks
 * scheduler/deadline threads on disk I/O.
 */
public final class AndroidTelemetrySink {
  private static final String TAG = "FASTTR";
  private static final String LOG_NAME = "translation-speed.log";
  private static final String PREV_LOG_NAME = "translation-speed.previous.log";
  private static final long MAX_BYTES = 512_000L;

  private final AndroidNetworkMonitor networkMonitor;
  private final Object fileLock = new Object();
  private final ThreadPoolExecutor writer;

  public AndroidTelemetrySink(AndroidNetworkMonitor networkMonitor) {
    this.networkMonitor = networkMonitor;
    AtomicInteger counter = new AtomicInteger();
    this.writer = new ThreadPoolExecutor(
        1,
        1,
        30L,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(256),
        r -> {
          Thread t = new Thread(r, "translation-log-" + counter.incrementAndGet());
          t.setDaemon(true);
          return t;
        },
        new ThreadPoolExecutor.DiscardPolicy());
    this.writer.allowCoreThreadTimeOut(true);
  }

  public static String sanitizeField(String value) {
    if (value == null || value.isEmpty()) {
      return "";
    }
    String clean = value.replace('\r', '_').replace('\n', '_').replace(' ', '_');
    return clean.length() > 160 ? clean.substring(0, 160) : clean;
  }

  public void trace(
      String module,
      long id,
      String event,
      int route,
      long elapsedMs,
      String endpoint,
      String networkFingerprint) {
    final String line = "module=" + sanitizeField(module)
        + " id=" + id
        + " event=" + sanitizeField(event)
        + " route=" + route
        + " elapsed_ms=" + elapsedMs
        + " endpoint=" + sanitizeField(endpoint)
        + " net=" + sanitizeField(networkFingerprint);
    writer.execute(() -> writeLine(line));
  }

  private void writeLine(String line) {
    try {
      Log.i(TAG, line);
    } catch (Throwable ignored) {
    }
    Context ctx = networkMonitor.context();
    if (ctx == null) {
      return;
    }
    try {
      synchronized (fileLock) {
        File dir = ctx.getFilesDir();
        File file = new File(dir, LOG_NAME);
        if (file.length() > MAX_BYTES) {
          File old = new File(dir, PREV_LOG_NAME);
          if (old.exists() && !old.delete()) {
            return;
          }
          if (!file.renameTo(old)) {
            return;
          }
        }
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
        try (FileOutputStream out = new FileOutputStream(file, true)) {
          out.write((stamp + " " + line + '\n').getBytes(StandardCharsets.UTF_8));
        }
      }
    } catch (Throwable ignored) {
    }
  }
}
