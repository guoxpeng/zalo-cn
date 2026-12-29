package com.translationcore.engine;

import com.translationcore.model.ConfigRecord;
import com.translationcore.model.ConfigStatus;
import com.translationcore.model.RoutePlan;
import com.translationcore.model.TranslationResult;
import com.translationcore.port.TelemetrySink;

/**
 * Stateless per-request gateway contract returning immutable TranslationResult instances.
 * Contains zero shared mutable lastError / lastRoute state.
 */
public final class TranslationGateway {
  private final TranslationEngine engine;

  public TranslationGateway(TranslationEngine engine) {
    this.engine = engine;
  }

  public TranslationResult execute(
      String cacheKey,
      ConfigRecord config,
      RoutePlan plan,
      TranslationEngine.Runner primary,
      TranslationEngine.Runner hedge,
      TranslationEngine.Runner secondaryAi,
      TranslationEngine.Runner bing,
      TranslationEngine.Runner myMemory,
      TelemetrySink sink) {
    if (config != null && config.status != ConfigStatus.OK) {
      return new TranslationResult(
          null,
          config.status == ConfigStatus.UNREADABLE ? "config_unreadable" : "config_invalid",
          -1,
          false,
          0L);
    }
    return engine.translate(cacheKey, plan, primary, hedge, secondaryAi, bing, myMemory, sink);
  }
}
