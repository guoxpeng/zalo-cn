package com.translationcore.model;

/** Immutable route scheduling plan for a single translation request. */
public final class RoutePlan {
  public final long budgetMs;
  public final long hedgeMs;
  public final long secondaryAiMs;
  public final long bingMs;
  public final long myMemoryMs;
  public final long primaryDelayMs;
  public final String reason;

  public RoutePlan(long budgetMs, long hedgeMs, long secondaryAiMs, long bingMs) {
    this(budgetMs, hedgeMs, secondaryAiMs, bingMs, bingMs + 2000L, 0L, "default");
  }

  public RoutePlan(long budgetMs, long hedgeMs, long secondaryAiMs, long bingMs, long myMemoryMs) {
    this(budgetMs, hedgeMs, secondaryAiMs, bingMs, myMemoryMs, 0L, "default");
  }

  public RoutePlan(
      long budgetMs,
      long hedgeMs,
      long secondaryAiMs,
      long bingMs,
      long myMemoryMs,
      long primaryDelayMs) {
    this(budgetMs, hedgeMs, secondaryAiMs, bingMs, myMemoryMs, primaryDelayMs, "default");
  }

  public RoutePlan(
      long budgetMs,
      long hedgeMs,
      long secondaryAiMs,
      long bingMs,
      long myMemoryMs,
      long primaryDelayMs,
      String reason) {
    if (budgetMs < 1L) {
      throw new IllegalArgumentException("budget must be positive");
    }
    this.budgetMs = budgetMs;
    this.hedgeMs = hedgeMs;
    this.secondaryAiMs = secondaryAiMs;
    this.bingMs = bingMs;
    this.myMemoryMs = myMemoryMs;
    this.primaryDelayMs = Math.max(0L, primaryDelayMs);
    this.reason = reason == null ? "default" : reason;
  }

  public long delayFor(RouteId id) {
    switch (id) {
      case PRIMARY:
        return primaryDelayMs;
      case HEDGE:
        return hedgeMs;
      case SECONDARY_AI:
        return secondaryAiMs;
      case BING:
        return bingMs;
      case MYMEMORY:
        return myMemoryMs;
      default:
        return 0L;
    }
  }
}
