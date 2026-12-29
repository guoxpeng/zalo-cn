package com.translationcore.model;

/** Metadata describing a translation provider's protocol capabilities. */
public final class ProviderCapabilities {
  public final boolean streaming;
  public final int maxUtf8Bytes;
  public final boolean requiresCredential;
  public final boolean potentiallyBillable;

  public ProviderCapabilities(
      boolean streaming,
      int maxUtf8Bytes,
      boolean requiresCredential,
      boolean potentiallyBillable) {
    this.streaming = streaming;
    this.maxUtf8Bytes = maxUtf8Bytes;
    this.requiresCredential = requiresCredential;
    this.potentiallyBillable = potentiallyBillable;
  }
}
