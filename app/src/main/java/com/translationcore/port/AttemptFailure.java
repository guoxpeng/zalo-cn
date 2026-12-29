package com.translationcore.port;

/** Structured failure thrown by a provider attempt. */
public final class AttemptFailure extends Exception {
  public final String code;
  public final boolean fatal;

  public AttemptFailure(String code, boolean fatal) {
    super(code);
    this.code = code;
    this.fatal = fatal;
  }
}
