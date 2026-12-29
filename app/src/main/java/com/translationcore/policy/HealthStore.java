package com.translationcore.policy;

import com.translationcore.port.Clock;
import java.util.concurrent.ConcurrentHashMap;

/** Tracks short-lived weak-network observations and non-renewing fast-path leases. */
public final class HealthStore {
  private static final int MAX_ENTRIES = 48;

  private final Clock clock;
  private final ConcurrentHashMap<String, Long> weakUntil = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Long> memoryUntil = new ConcurrentHashMap<>();

  public HealthStore() {
    this(Clock.SYSTEM);
  }

  public HealthStore(Clock clock) {
    this.clock = clock == null ? Clock.SYSTEM : clock;
  }

  public boolean isWeak(String healthKey) {
    Long until = weakUntil.get(healthKey);
    return until != null && until > clock.nanoTime();
  }

  public boolean hasMemoryLease(String healthKey) {
    Long until = memoryUntil.get(healthKey);
    return until != null && until > clock.nanoTime();
  }

  public void markWeak(String healthKey) {
    if (weakUntil.size() > MAX_ENTRIES) {
      weakUntil.clear();
    }
    weakUntil.put(healthKey, clock.nanoTime() + RoutePolicy.WEAK_TTL_NANOS);
  }

  public void grantMemoryLeaseIfAbsent(String healthKey) {
    if (memoryUntil.size() > MAX_ENTRIES) {
      memoryUntil.clear();
    }
    long now = clock.nanoTime();
    Long lease = memoryUntil.get(healthKey);
    if (lease == null || lease < now) {
      memoryUntil.put(healthKey, now + RoutePolicy.MEMORY_LEASE_NANOS);
    }
  }

  public void revokeMemoryLease(String healthKey) {
    memoryUntil.remove(healthKey);
  }

  public void observeOutcome(String healthKey, String event, int route, long elapsedMs) {
    if (route == 4 && "success".equals(event)) {
      grantMemoryLeaseIfAbsent(healthKey);
    }
    if ((route == 4 && event.startsWith("failure_")) || (route == 0 && "success".equals(event))) {
      revokeMemoryLease(healthKey);
    }
    if ((route == 0 && event.startsWith("failure_"))
        || ("success".equals(event) && (route > 0 || elapsedMs > RoutePolicy.SLOW_SUCCESS_THRESHOLD_MS))
        || "end_deadline".equals(event)) {
      markWeak(healthKey);
    }
  }

  public void clear() {
    weakUntil.clear();
    memoryUntil.clear();
  }
}
