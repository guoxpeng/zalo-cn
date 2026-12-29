package com.translationcore.model;

/** Immutable network state snapshot; does not claim root-level UID routing proof. */
public final class NetworkSnapshot {
  public static final NetworkSnapshot UNKNOWN = new NetworkSnapshot("unknown", false, false, 0L);

  public final String fingerprint;
  public final boolean cellular;
  public final boolean metered;
  public final long capturedAtNanos;

  public NetworkSnapshot(String fingerprint, boolean cellular, boolean metered, long capturedAtNanos) {
    this.fingerprint = (fingerprint == null || fingerprint.isEmpty()) ? "unknown" : fingerprint;
    this.cellular = cellular;
    this.metered = metered;
    this.capturedAtNanos = capturedAtNanos;
  }
}
