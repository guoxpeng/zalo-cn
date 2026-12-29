package com.translationcore.port;

import com.translationcore.model.RouteId;

/** Execution context exposed to a running provider attempt. */
public interface AttemptContext {
  RouteId routeId();

  int route();

  long remainingMs();

  boolean cancelled();

  void check() throws AttemptFailure;

  void onCancel(Runnable action);

  void event(String name);

  void receivedResponse();

  void firstText();

  void activity();
}
