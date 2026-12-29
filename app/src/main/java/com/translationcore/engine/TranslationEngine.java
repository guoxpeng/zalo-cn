package com.translationcore.engine;

import com.translationcore.model.AttemptState;
import com.translationcore.model.RouteId;
import com.translationcore.model.RoutePlan;
import com.translationcore.model.TelemetryEvent;
import com.translationcore.model.TranslationResult;
import com.translationcore.policy.RoutePolicy;
import com.translationcore.port.AttemptContext;
import com.translationcore.port.AttemptFailure;
import com.translationcore.port.Clock;
import com.translationcore.port.TelemetrySink;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure Java bounded request scheduler.
 * Preserves the verified 4-primary / 2-backup pool split, coalescing, single terminal state,
 * generation-guarded caching and non-blocking cancellation semantics.
 */
public final class TranslationEngine implements AutoCloseable {
  @FunctionalInterface
  public interface Runner {
    String run(AttemptContext attempt) throws Exception;
  }

  /** Lightweight in-memory callback invoked synchronously before result completion (e.g. HealthStore). */
  @FunctionalInterface
  public interface OutcomeListener {
    void onEvent(TelemetryEvent event);
  }

  private static final AtomicLong IDS = new AtomicLong();
  private static final ThreadLocal<AttemptContext> CURRENT = new ThreadLocal<>();

  public static AttemptContext currentAttempt() {
    return CURRENT.get();
  }

  private final Clock clock;
  private final ThreadPoolExecutor workers;
  private final ThreadPoolExecutor backups;
  private final ScheduledExecutorService timers;
  private final ThreadPoolExecutor canceller;
  private final AsyncTelemetryDispatcher telemetryDispatcher;
  private final ConcurrentMap<String, CallEntry> inFlight = new ConcurrentHashMap<>();
  private final TranslationCache cache;

  private static ThreadFactory namedDaemonFactory(String prefix) {
    AtomicInteger counter = new AtomicInteger();
    return runnable -> {
      Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
      thread.setDaemon(true);
      return thread;
    };
  }

  public TranslationEngine(int threads, int queueCapacity) {
    this(threads, queueCapacity, Clock.SYSTEM);
  }

  public TranslationEngine(int threads, int queueCapacity, Clock clock) {
    this.clock = clock == null ? Clock.SYSTEM : clock;
    this.cache = new TranslationCache(this.clock);
    int reserve = Math.min(2, Math.max(1, threads / 3));
    int primary = Math.max(1, threads - reserve);
    workers = new ThreadPoolExecutor(
        primary,
        primary,
        30L,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(queueCapacity),
        namedDaemonFactory("translation-primary"),
        new ThreadPoolExecutor.AbortPolicy());
    workers.allowCoreThreadTimeOut(true);
    backups = new ThreadPoolExecutor(
        reserve,
        reserve,
        30L,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(queueCapacity),
        namedDaemonFactory("translation-backup"),
        new ThreadPoolExecutor.AbortPolicy());
    backups.allowCoreThreadTimeOut(true);
    timers = Executors.newSingleThreadScheduledExecutor(namedDaemonFactory("translation-deadline"));
    canceller = new ThreadPoolExecutor(
        2,
        2,
        30L,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(64),
        namedDaemonFactory("translation-cancel"),
        new ThreadPoolExecutor.DiscardPolicy());
    canceller.allowCoreThreadTimeOut(true);
    telemetryDispatcher = new AsyncTelemetryDispatcher(512);
  }

  public void clearCache() {
    cache.clear();
  }

  public int cacheSize() {
    return cache.size();
  }

  public int activeCalls() {
    return inFlight.size();
  }

  public TranslationResult translate(
      String key,
      RoutePlan plan,
      Runner primary,
      Runner hedge,
      Runner secondaryAi,
      Runner bing,
      TelemetrySink sink) {
    return translate(key, plan, primary, hedge, secondaryAi, bing, null, sink);
  }

  public TranslationResult translate(
      String key,
      RoutePlan plan,
      Runner primary,
      Runner hedge,
      Runner secondaryAi,
      Runner bing,
      Runner myMemory,
      TelemetrySink sink) {
    return translate(key, plan, primary, hedge, secondaryAi, bing, myMemory, null, sink);
  }

  public TranslationResult translate(
      String key,
      RoutePlan plan,
      Runner primary,
      Runner hedge,
      Runner secondaryAi,
      Runner bing,
      Runner myMemory,
      OutcomeListener memoryListener,
      TelemetrySink sink) {
    if (key == null || primary == null) {
      return new TranslationResult(null, "invalid_request", -1, false, 0L);
    }
    TranslationResult cached = cache.get(key);
    if (cached != null) {
      TelemetryEvent cacheEvent = new TelemetryEvent(0L, "cache", cached.route, 0L);
      emitMemory(memoryListener, cacheEvent);
      telemetryDispatcher.dispatch(sink, cacheEvent);
      return cached;
    }
    CallEntry fresh = new CallEntry(
        this,
        key,
        plan,
        new Runner[]{primary, hedge, secondaryAi, bing, myMemory},
        cache.currentGeneration());
    CallEntry existing = inFlight.putIfAbsent(key, fresh);
    CallEntry call = existing == null ? fresh : existing;
    if (memoryListener != null) {
      call.memoryListeners.add(memoryListener);
    }
    if (sink != null) {
      call.sinks.add(sink);
    }
    if (existing == null) {
      call.start();
    } else {
      call.emitEvent("coalesced", -1);
    }
    try {
      long remaining = Math.max(1L, (call.deadlineNanos - clock.nanoTime()) / 1_000_000L);
      return call.result.get(remaining + 50L, TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return new TranslationResult(null, "interrupted", -1, false, call.elapsedMs());
    } catch (TimeoutException e) {
      call.finish(null, "deadline", -1);
      return new TranslationResult(null, "deadline", -1, false, call.elapsedMs());
    } catch (ExecutionException e) {
      return new TranslationResult(null, "internal", -1, false, call.elapsedMs());
    } finally {
      if (memoryListener != null) {
        call.memoryListeners.remove(memoryListener);
      }
      if (sink != null) {
        call.sinks.remove(sink);
      }
    }
  }

  private void dispatchCancel(Runnable action) {
    try {
      canceller.execute(() -> {
        try {
          action.run();
        } catch (Throwable ignored) {
        }
      });
    } catch (RejectedExecutionException ignored) {
    }
  }

  private static void emitMemory(OutcomeListener listener, TelemetryEvent event) {
    if (listener == null) {
      return;
    }
    try {
      listener.onEvent(event);
    } catch (Throwable ignored) {
    }
  }

  private static final class AttemptImpl implements AttemptContext {
    private final CallEntry entry;
    private final RouteId id;
    private final List<Runnable> cancelActions = new CopyOnWriteArrayList<>();
    private volatile Future<?> future;
    private volatile boolean hasResponse;
    private volatile boolean finished;
    private volatile long lastActivityNanos;
    private volatile AttemptState state = AttemptState.SCHEDULED;

    AttemptImpl(CallEntry entry, RouteId id) {
      this.entry = entry;
      this.id = id;
    }

    @Override
    public RouteId routeId() {
      return id;
    }

    @Override
    public int route() {
      return id.slot();
    }

    @Override
    public long remainingMs() {
      return Math.max(0L, (entry.deadlineNanos - entry.engine.clock.nanoTime()) / 1_000_000L);
    }

    @Override
    public boolean cancelled() {
      return entry.result.isDone() || Thread.currentThread().isInterrupted();
    }

    @Override
    public void check() throws AttemptFailure {
      if (cancelled() || remainingMs() == 0L) {
        throw new AttemptFailure("cancelled", false);
      }
    }

    @Override
    public void onCancel(Runnable action) {
      if (action == null) {
        return;
      }
      cancelActions.add(action);
      if (entry.result.isDone()) {
        entry.engine.dispatchCancel(action);
      }
    }

    @Override
    public void event(String name) {
      entry.emitEvent(name, id.slot());
    }

    @Override
    public void receivedResponse() {
      event("headers");
    }

    @Override
    public void firstText() {
      hasResponse = true;
      activity();
      event("first_text");
    }

    @Override
    public void activity() {
      lastActivityNanos = entry.engine.clock.nanoTime();
    }

    void cancel() {
      if (!finished) {
        state = AttemptState.CANCELLED;
      }
      Future<?> task = future;
      if (task != null) {
        task.cancel(true);
      }
      for (Runnable action : cancelActions) {
        entry.engine.dispatchCancel(action);
      }
    }
  }

  private static final class CallEntry {
    final TranslationEngine engine;
    final String key;
    final RoutePlan plan;
    final Runner[] runners;
    final long id = IDS.incrementAndGet();
    final long startNanos;
    final long deadlineNanos;
    final long cacheGeneration;
    final CompletableFuture<TranslationResult> result = new CompletableFuture<>();
    final List<OutcomeListener> memoryListeners = new CopyOnWriteArrayList<>();
    final List<TelemetrySink> sinks = new CopyOnWriteArrayList<>();
    final List<ScheduledFuture<?>> scheduled = new CopyOnWriteArrayList<>();
    final AttemptImpl[] attempts = new AttemptImpl[5];
    final boolean[] started = new boolean[5];
    volatile String lastError = "failed";

    CallEntry(
        TranslationEngine engine,
        String key,
        RoutePlan plan,
        Runner[] runners,
        long cacheGeneration) {
      this.engine = engine;
      this.key = key;
      this.plan = plan;
      this.runners = runners;
      this.cacheGeneration = cacheGeneration;
      this.startNanos = engine.clock.nanoTime();
      this.deadlineNanos = startNanos + TimeUnit.MILLISECONDS.toNanos(plan.budgetMs);
    }

    long elapsedMs() {
      return (engine.clock.nanoTime() - startNanos) / 1_000_000L;
    }

    void emitEvent(String name, int route) {
      TelemetryEvent event = new TelemetryEvent(id, name, route, elapsedMs());
      for (OutcomeListener listener : memoryListeners) {
        emitMemory(listener, event);
      }
      for (TelemetrySink sink : sinks) {
        engine.telemetryDispatcher.dispatch(sink, event);
      }
    }

    void start() {
      emitEvent("start", 0);
      scheduled.add(engine.timers.schedule(
          () -> finish(null, "deadline", -1), plan.budgetMs, TimeUnit.MILLISECONDS));
      long[] delays = {
        0L, plan.hedgeMs, plan.secondaryAiMs, plan.bingMs, plan.myMemoryMs
      };
      for (int i = 1; i < runners.length; i++) {
        if (runners[i] != null) {
          scheduleSlot(i, Math.max(0L, delays[i]));
        }
      }
      if (plan.primaryDelayMs == 0L) {
        launch(0);
      } else {
        scheduleSlot(0, plan.primaryDelayMs);
      }
    }

    void scheduleSlot(final int slot, long delayMs) {
      scheduled.add(engine.timers.schedule(() -> {
        if (result.isDone()) {
          return;
        }
        // Do not duplicate a healthy stream that already delivered response text.
        if (slot == 1) {
          AttemptImpl primary = attempts[0];
          if (primary != null && primary.hasResponse) {
            return;
          }
        }
        if (slot > 1) {
          AttemptImpl primary = attempts[0];
          if (primary != null
              && primary.hasResponse
              && !primary.finished
              && engine.clock.nanoTime() - primary.lastActivityNanos < RoutePolicy.HEALTHY_STREAM_ACTIVITY_WINDOW_NANOS) {
            scheduleSlot(slot, RoutePolicy.BACKUP_DEFER_STEP_MS);
            return;
          }
        }
        launch(slot);
      }, delayMs, TimeUnit.MILLISECONDS));
    }

    void launch(int slot) {
      final AttemptImpl attempt;
      synchronized (this) {
        if (result.isDone() || started[slot] || runners[slot] == null) {
          return;
        }
        started[slot] = true;
        attempt = new AttemptImpl(this, RouteId.fromSlot(slot));
        attempt.state = AttemptState.QUEUED;
        attempts[slot] = attempt;
      }
      try {
        emitEvent("queued", slot);
        ThreadPoolExecutor pool = slot < 2 ? engine.workers : engine.backups;
        attempt.future = pool.submit(() -> {
          CURRENT.set(attempt);
          attempt.state = AttemptState.RUNNING;
          try {
            attempt.check();
            emitEvent("attempt", slot);
            String value = runners[slot].run(attempt);
            if (value != null && !value.trim().isEmpty()) {
              attempt.state = AttemptState.SUCCEEDED;
              attempt.finished = true;
              finish(value.trim(), null, slot);
              return;
            }
            failed(slot, "empty", false);
          } catch (AttemptFailure e) {
            failed(slot, e.code, e.fatal);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failed(slot, "cancelled", false);
          } catch (Throwable e) {
            failed(slot, e.getClass().getSimpleName(), false);
          } finally {
            CURRENT.remove();
          }
        });
        if (result.isDone()) {
          attempt.cancel();
        }
      } catch (RejectedExecutionException e) {
        failed(slot, "busy", false);
      }
    }

    void failed(int slot, String error, boolean fatal) {
      if (result.isDone()) {
        return;
      }
      if (attempts[slot] != null) {
        attempts[slot].finished = true;
        attempts[slot].state = AttemptState.FAILED;
      }
      lastError = error;
      emitEvent("failure_" + error, slot);
      if (fatal && slot == 0) {
        finish(null, error, -1);
        return;
      }
      int next = -1;
      synchronized (this) {
        for (int i = slot + 1; i < runners.length; i++) {
          if (runners[i] != null && !started[i]) {
            next = i;
            break;
          }
        }
      }
      if (next < 0) {
        synchronized (this) {
          for (int i = 0; i < slot; i++) {
            if (runners[i] != null && !started[i]) {
              next = i;
              break;
            }
          }
        }
      }
      if (next >= 0) {
        launch(next);
        return;
      }
      synchronized (this) {
        for (int i = 0; i < runners.length; i++) {
          if (runners[i] != null && !started[i]) {
            return;
          }
          AttemptImpl other = attempts[i];
          if (other != null && !other.finished && i != slot) {
            return;
          }
        }
      }
      finish(null, lastError, -1);
    }

    void finish(String text, String error, int route) {
      if (text != null && engine.clock.nanoTime() >= deadlineNanos) {
        text = null;
        error = "deadline";
        route = -1;
      }
      TranslationResult value = new TranslationResult(text, error, route, false, elapsedMs());
      // Snapshot listeners before complete() so callers unregistering on wakeup cannot lose terminal events.
      List<OutcomeListener> completionListeners = new ArrayList<>(memoryListeners);
      List<TelemetrySink> completionSinks = new ArrayList<>(sinks);
      if (!result.complete(value)) {
        return;
      }
      if (text != null) {
        engine.cache.putIfGenerationMatches(key, value, cacheGeneration);
      }
      TelemetryEvent terminal = new TelemetryEvent(
          id, text == null ? "end_" + error : "success", route, value.elapsedMs);
      for (OutcomeListener listener : completionListeners) {
        emitMemory(listener, terminal);
      }
      for (TelemetrySink sink : completionSinks) {
        engine.telemetryDispatcher.dispatch(sink, terminal);
      }
      for (ScheduledFuture<?> timer : scheduled) {
        timer.cancel(false);
      }
      for (int i = 0; i < attempts.length; i++) {
        AttemptImpl attempt = attempts[i];
        if (attempt != null && i != route) {
          attempt.cancel();
        }
      }
      engine.workers.purge();
      engine.backups.purge();
      engine.inFlight.remove(key, this);
    }
  }

  @Override
  public void close() {
    for (CallEntry call : inFlight.values()) {
      call.finish(null, "shutdown", -1);
    }
    workers.shutdownNow();
    backups.shutdownNow();
    timers.shutdownNow();
    canceller.shutdownNow();
    telemetryDispatcher.close();
  }
}
