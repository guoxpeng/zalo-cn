package com.translationcore.engine;

import com.translationcore.model.TelemetryEvent;
import com.translationcore.port.TelemetrySink;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded single-threaded asynchronous telemetry dispatcher.
 * Ensures slow observers or disk logging can never block scheduler deadlines or worker threads.
 */
public final class AsyncTelemetryDispatcher implements AutoCloseable {
  private final ThreadPoolExecutor executor;
  private final AtomicLong droppedCount = new AtomicLong();

  public AsyncTelemetryDispatcher(int queueCapacity) {
    AtomicInteger counter = new AtomicInteger();
    this.executor = new ThreadPoolExecutor(
        1,
        1,
        30L,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(Math.max(16, queueCapacity)),
        r -> {
          Thread t = new Thread(r, "translation-telemetry-" + counter.incrementAndGet());
          t.setDaemon(true);
          return t;
        },
        new ThreadPoolExecutor.AbortPolicy());
    this.executor.allowCoreThreadTimeOut(true);
  }

  public void dispatch(TelemetrySink sink, TelemetryEvent event) {
    if (sink == null || event == null) {
      return;
    }
    try {
      executor.execute(() -> {
        try {
          sink.onEvent(event);
        } catch (Throwable ignored) {
        }
      });
    } catch (RejectedExecutionException e) {
      droppedCount.incrementAndGet();
    }
  }

  public long droppedCount() {
    return droppedCount.get();
  }

  @Override
  public void close() {
    executor.shutdownNow();
  }
}
