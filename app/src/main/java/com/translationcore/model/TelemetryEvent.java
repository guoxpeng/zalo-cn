package com.translationcore.model;

/** Immutable metadata-only telemetry event; never carries source/translated text or secrets. */
public final class TelemetryEvent {
  public final long requestId;
  public final String event;
  public final int route;
  public final long elapsedMs;

  public TelemetryEvent(long requestId, String event, int route, long elapsedMs) {
    this.requestId = requestId;
    this.event = event == null ? "" : event;
    this.route = route;
    this.elapsedMs = elapsedMs;
  }
}
