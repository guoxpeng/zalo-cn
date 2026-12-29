package com.translationcore.model;

/** Status of loading or validating a module configuration snapshot. */
public enum ConfigStatus {
  OK,
  MISSING,
  UNREADABLE,
  INVALID
}
