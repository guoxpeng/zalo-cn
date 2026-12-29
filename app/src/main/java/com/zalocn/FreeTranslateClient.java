package com.zalocn;

import com.translationandroid.provider.FreeProviderClient;
import com.translationcore.engine.TranslationEngine;
import com.translationcore.port.AttemptContext;
import com.translationcore.port.AttemptFailure;

/** Thin facade delegating legacy free engine calls to unified FreeProviderClient. */
public class FreeTranslateClient {
  public static String translate(String engine, String text, String from, String to) {
    AttemptContext attempt = TranslationEngine.currentAttempt();
    if (attempt != null) {
      try {
        return FreeProviderClient.translate(engine, text, from, to, attempt);
      } catch (Throwable t) {
        ModLog.w("[ZALO-ZH]", "free translate " + engine + " fail: " + t.getClass().getSimpleName());
        return null;
      }
    }
    try (TranslationEngine standalone = new TranslationEngine(1, 2)) {
      com.translationcore.model.TranslationResult res = standalone.translate(
          "legacy-free-" + System.nanoTime(),
          new com.translationcore.model.RoutePlan(8000L, 0L, 0L, 0L),
          a -> FreeProviderClient.translate(engine, text, from, to, a),
          null, null, null, null);
      return res.text;
    }
  }
}
