package com.translationcore.model;

/** Typed identifier for a translation route slot. */
public enum RouteId {
  PRIMARY(0, "primary"),
  HEDGE(1, "same-api-retry"),
  SECONDARY_AI(2, "deepseek"),
  BING(3, "bing"),
  MYMEMORY(4, "mymemory");

  private final int slot;
  private final String defaultLabel;

  RouteId(int slot, String defaultLabel) {
    this.slot = slot;
    this.defaultLabel = defaultLabel;
  }

  public int slot() {
    return slot;
  }

  public String defaultLabel() {
    return defaultLabel;
  }

  public String labelForEngine(String primaryEngine) {
    if (this == PRIMARY) {
      return (primaryEngine == null || primaryEngine.isEmpty()) ? "ai" : primaryEngine;
    }
    return defaultLabel;
  }

  public static RouteId fromSlot(int slot) {
    for (RouteId id : values()) {
      if (id.slot == slot) {
        return id;
      }
    }
    return null;
  }
}
