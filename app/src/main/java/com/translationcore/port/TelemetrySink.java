package com.translationcore.port;

import com.translationcore.model.TelemetryEvent;

/** Receives metadata-only lifecycle events from the core engine. */
public interface TelemetrySink {
  void onEvent(TelemetryEvent event);
}
