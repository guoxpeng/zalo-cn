package com.zalocn.controller;

/**
 * Guards outgoing draft translation application.
 * Validates the input snapshot still matches and preserves original text per user setting.
 * Intentionally exposes NO send/submit capability.
 */
public final class OutgoingTranslationController {
  public static final class DraftResult {
    public final boolean applied;
    public final String textToSet;
    public final String rejectReason;

    private DraftResult(boolean applied, String textToSet, String rejectReason) {
      this.applied = applied;
      this.textToSet = textToSet;
      this.rejectReason = rejectReason;
    }

    static DraftResult apply(String text) {
      return new DraftResult(true, text, null);
    }

    static DraftResult reject(String reason) {
      return new DraftResult(false, null, reason);
    }
  }

  private OutgoingTranslationController() {}

  public static DraftResult resolveDraftUpdate(
      String capturedInput,
      String currentInput,
      String translatedText,
      boolean keepOriginal) {
    if (capturedInput == null || capturedInput.trim().isEmpty()) {
      return DraftResult.reject("empty_source");
    }
    if (translatedText == null || translatedText.trim().isEmpty()) {
      return DraftResult.reject("empty_translation");
    }
    if (currentInput == null || !capturedInput.equals(currentInput)) {
      return DraftResult.reject("input_changed");
    }
    String clean = translatedText.trim();
    String output = keepOriginal ? (capturedInput + "\n" + clean) : clean;
    return DraftResult.apply(output);
  }
}
