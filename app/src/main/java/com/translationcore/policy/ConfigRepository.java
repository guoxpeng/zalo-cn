package com.translationcore.policy;

import com.translationcore.model.ConfigRecord;
import com.translationcore.model.ConfigStatus;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe immutable configuration repository with revision tracking.
 * Failed refreshes keep the last known valid snapshot instead of silently resetting to defaults.
 */
public final class ConfigRepository {
  private final AtomicLong revision = new AtomicLong();
  private final AtomicReference<ConfigRecord> current = new AtomicReference<>(
      ConfigRecord.fromRawMap(0L, null));
  private final AtomicReference<ConfigRecord> previous = new AtomicReference<>(null);

  public ConfigRecord current() {
    return current.get();
  }

  public ConfigRecord updateFromRawMap(Map<String, String> raw) {
    long nextRev = revision.incrementAndGet();
    ConfigRecord candidate = ConfigRecord.fromRawMap(nextRev, raw);
    if (candidate.status != ConfigStatus.OK) {
      ConfigRecord existing = current.get();
      if (existing.isUsable()) {
        return existing;
      }
      current.set(candidate);
      return candidate;
    }
    previous.set(current.get());
    current.set(candidate);
    return candidate;
  }

  /** Roll back to the immediately preceding valid snapshot when available. */
  public ConfigRecord rollback() {
    ConfigRecord prev = previous.get();
    if (prev == null || !prev.isUsable()) {
      return current.get();
    }
    current.set(prev);
    previous.set(null);
    return prev;
  }

  public long revision() {
    return revision.get();
  }
}
