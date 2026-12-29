package com.zalocn.controller;

/**
 * Pure policy helpers for recalled-message original recovery, strictly independent of translation
 * networking so archive lookup works offline.
 */
public final class RecallArchivePolicy {
  private RecallArchivePolicy() {}

  public static boolean isValidArchiveKey(String key) {
    return key != null && !key.trim().isEmpty();
  }

  public static boolean shouldArchiveMessage(boolean recallFeatureEnabled, String key, String content) {
    return recallFeatureEnabled
        && isValidArchiveKey(key)
        && content != null
        && !content.trim().isEmpty();
  }

  public static String formatRestoredText(String archivedOriginal) {
    if (archivedOriginal == null) {
      return null;
    }
    String clean = archivedOriginal.trim();
    return clean.isEmpty() ? null : clean;
  }
}
