package com.translationcore.model;

/** Explicit lifecycle states for an individual route attempt. */
public enum AttemptState {
  IDLE,
  SCHEDULED,
  QUEUED,
  RUNNING,
  SUCCEEDED,
  FAILED,
  CANCELLED
}
