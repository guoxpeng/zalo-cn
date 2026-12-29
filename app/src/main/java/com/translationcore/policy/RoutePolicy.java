package com.translationcore.policy;

import com.translationcore.model.RoutePlan;

/**
 * Versioned routing policy constants matching the verified 2026-12-28 baseline behavior.
 * Policy numeric tuning must be committed and verified separately from structural refactors.
 */
public final class RoutePolicy {
  public static final String POLICY_VERSION = "2026.12.28-baseline";
  public static final int LONG_TEXT_CHAR_THRESHOLD = 1600;
  public static final int MYMEMORY_MAX_UTF8_BYTES = 500;
  public static final long SHORT_BUDGET_MS = 9000L;
  public static final long LONG_BUDGET_MS = 18000L;
  public static final long PROBE_BUDGET_MS = 12000L;
  public static final long WEAK_TTL_NANOS = 90_000_000_000L;
  public static final long MEMORY_LEASE_NANOS = 60_000_000_000L;
  public static final long HEALTHY_STREAM_ACTIVITY_WINDOW_NANOS = 1_500_000_000L;
  public static final long BACKUP_DEFER_STEP_MS = 400L;
  public static final long SLOW_SUCCESS_THRESHOLD_MS = 3000L;

  private RoutePolicy() {}

  public static RoutePlan plan(
      boolean cellular,
      boolean freeBilibili,
      boolean longText,
      boolean weak,
      boolean configuredAi) {
    return plan(cellular, freeBilibili, longText, weak, configuredAi, false);
  }

  public static RoutePlan plan(
      boolean cellular,
      boolean freeBilibili,
      boolean longText,
      boolean weak,
      boolean configuredAi,
      boolean successfulMemoryPath) {
    long budget = longText ? LONG_BUDGET_MS : SHORT_BUDGET_MS;
    long ai = longText ? 8500L : (weak ? 1800L : 3800L);
    long bing = configuredAi ? ai + 1200L : ai;
    long memory = longText ? 14000L : 6200L;
    long hedge = weak ? 450L : 1400L;
    long primaryDelay = 0L;
    String reason = longText ? "long_text" : (weak ? "weak_default" : "normal_default");
    if (freeBilibili && !longText) {
      // Avoid crowding a weak radio with duplicate TLS connections.
      // Callers also disable the same-API hedge runner on cellular.
      hedge = 2500L;
      ai = 3000L;
      bing = successfulMemoryPath ? 3500L : 2200L;
      memory = successfulMemoryPath ? 0L : (weak ? 150L : (cellular ? 350L : 900L));
      if (successfulMemoryPath) {
        primaryDelay = 1800L;
        reason = cellular ? "cellular_free_warm_memory" : "weak_wifi_free_warm_memory";
      } else {
        reason = cellular ? (weak ? "cellular_free_cold_weak" : "cellular_free_cold")
            : (weak ? "wifi_free_cold_weak" : "wifi_free_cold");
      }
    }
    return new RoutePlan(budget, hedge, ai, bing, memory, primaryDelay, reason);
  }
}
