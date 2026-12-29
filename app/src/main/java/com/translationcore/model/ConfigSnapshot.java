package com.translationcore.model;

/** Immutable configuration snapshot for a single translation request. */
public final class ConfigSnapshot {
  public final String modulePackage;
  public final String engine;
  public final String baseUrl;
  public final String apiKey;
  public final String model;
  public final String customPrompt;
  public final ConfigSnapshot secondaryAi;

  public ConfigSnapshot(
      String modulePackage,
      String engine,
      String baseUrl,
      String apiKey,
      String model,
      String customPrompt,
      ConfigSnapshot secondaryAi) {
    this.modulePackage = nonNull(modulePackage);
    String normalizedEngine = nonNull(engine);
    this.engine = normalizedEngine.isEmpty() ? "ai" : normalizedEngine;
    this.baseUrl = nonNull(baseUrl);
    this.apiKey = nonNull(apiKey);
    this.model = nonNull(model);
    this.customPrompt = nonNull(customPrompt);
    this.secondaryAi = secondaryAi;
  }

  private static String nonNull(String value) {
    return value == null ? "" : value;
  }

  public boolean hasSecondaryAi() {
    return secondaryAi != null && !secondaryAi.apiKey.isEmpty() && !secondaryAi.baseUrl.equals(this.baseUrl);
  }
}
