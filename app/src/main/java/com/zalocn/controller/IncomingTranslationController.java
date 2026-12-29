package com.zalocn.controller;

/** Guards applying incoming message translations to potentially recycled or switched chat rows. */
public final class IncomingTranslationController {
  private IncomingTranslationController() {}

  public static boolean canApplyResult(
      ChatRowBindingToken requestToken,
      ChatRowBindingToken currentRowToken,
      String translatedText) {
    if (requestToken == null || currentRowToken == null) {
      return false;
    }
    if (translatedText == null || translatedText.trim().isEmpty()) {
      return false;
    }
    return requestToken.matches(currentRowToken);
  }
}
