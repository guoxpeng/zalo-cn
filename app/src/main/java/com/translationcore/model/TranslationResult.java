package com.translationcore.model;

/** Immutable per-request result carrying route, cache status, error code and timing. */
public final class TranslationResult {
  public final String text;
  public final String error;
  public final ErrorKind errorKind;
  public final RouteId routeId;
  public final int route;
  public final boolean fromCache;
  public final long elapsedMs;

  public TranslationResult(String text, String error, int route, long elapsedMs) {
    this(text, error, route, false, elapsedMs);
  }

  public TranslationResult(String text, String error, int route, boolean fromCache, long elapsedMs) {
    this.text = text;
    this.error = error;
    this.errorKind = ErrorKind.classify(error);
    this.route = route;
    this.routeId = RouteId.fromSlot(route);
    this.fromCache = fromCache;
    this.elapsedMs = elapsedMs;
  }

  public boolean isSuccess() {
    return text != null;
  }
}
