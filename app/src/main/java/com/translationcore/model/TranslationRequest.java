package com.translationcore.model;

/** Immutable request object passed into the core scheduler. */
public final class TranslationRequest {
  public final String cacheKey;
  public final String text;
  public final String sourceLang;
  public final String targetLang;
  public final String context;
  public final ConfigSnapshot config;
  public final NetworkSnapshot network;

  public TranslationRequest(
      String cacheKey,
      String text,
      String sourceLang,
      String targetLang,
      String context,
      ConfigSnapshot config,
      NetworkSnapshot network) {
    this.cacheKey = cacheKey;
    this.text = text == null ? "" : text;
    this.sourceLang = sourceLang == null ? "auto" : sourceLang;
    this.targetLang = targetLang == null ? "" : targetLang;
    this.context = context == null ? "" : context;
    this.config = config;
    this.network = network == null ? NetworkSnapshot.UNKNOWN : network;
  }
}
