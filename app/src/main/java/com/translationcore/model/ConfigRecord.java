package com.translationcore.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Unified immutable configuration record shared by both modules.
 * Preserves all known keys plus unknown extension fields so migrations never drop user data.
 */
public final class ConfigRecord {
  public static final String KEY_ENABLED = "enabled";
  public static final String KEY_ENGINE = "engine";
  public static final String KEY_BASE_URL = "baseUrl";
  public static final String KEY_API_KEY = "apiKey";
  public static final String KEY_MODEL = "model";
  public static final String KEY_CUSTOM_PROMPT = "customPrompt";
  public static final String KEY_KEEP_ORIGINAL = "inputKeepOriginal";
  public static final String KEY_INCOMING_LANG = "incomingTargetLang";
  public static final String KEY_OUTGOING_LANG = "outgoingTargetLang";
  public static final String KEY_UI_LOCALIZE = "uiLocalize";
  public static final String KEY_RECALL_ORIGINAL = "recallOriginal";
  public static final String KEY_MODEL_PROFILES = "modelProfiles";

  public final long revision;
  public final ConfigStatus status;
  public final boolean enabled;
  public final String engine;
  public final String baseUrl;
  public final String apiKey;
  public final String model;
  public final String customPrompt;
  public final boolean inputKeepOriginal;
  public final String incomingTargetLang;
  public final String outgoingTargetLang;
  public final boolean uiLocalize;
  public final boolean recallOriginal;
  public final String modelProfilesJson;
  public final Map<String, String> extras;

  public ConfigRecord(
      long revision,
      ConfigStatus status,
      boolean enabled,
      String engine,
      String baseUrl,
      String apiKey,
      String model,
      String customPrompt,
      boolean inputKeepOriginal,
      String incomingTargetLang,
      String outgoingTargetLang,
      boolean uiLocalize,
      boolean recallOriginal,
      String modelProfilesJson,
      Map<String, String> extras) {
    this.revision = revision;
    this.status = status == null ? ConfigStatus.INVALID : status;
    this.enabled = enabled;
    this.engine = nonEmptyOr(engine, "ai");
    this.baseUrl = nonNull(baseUrl);
    this.apiKey = nonNull(apiKey);
    this.model = nonNull(model);
    this.customPrompt = nonNull(customPrompt);
    this.inputKeepOriginal = inputKeepOriginal;
    this.incomingTargetLang = nonEmptyOr(incomingTargetLang, "zh");
    this.outgoingTargetLang = nonEmptyOr(outgoingTargetLang, "vi");
    this.uiLocalize = uiLocalize;
    this.recallOriginal = recallOriginal;
    this.modelProfilesJson = nonNull(modelProfilesJson);
    if (extras == null || extras.isEmpty()) {
      this.extras = Collections.emptyMap();
    } else {
      this.extras = Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }
  }

  public static ConfigRecord fromRawMap(long revision, Map<String, String> raw) {
    if (raw == null) {
      return new ConfigRecord(
          revision, ConfigStatus.UNREADABLE, false, "ai", "", "", "", "",
          true, "zh", "vi", true, true, "", Collections.emptyMap());
    }
    if (raw.isEmpty()) {
      return new ConfigRecord(
          revision, ConfigStatus.MISSING, false, "ai", "", "", "", "",
          true, "zh", "vi", true, true, "", Collections.emptyMap());
    }
    Map<String, String> extras = new LinkedHashMap<>();
    for (Map.Entry<String, String> entry : raw.entrySet()) {
      String k = entry.getKey();
      if (k == null || entry.getValue() == null || isKnownKey(k)) {
        continue;
      }
      extras.put(k, entry.getValue());
    }
    boolean enabled = !"false".equals(raw.get(KEY_ENABLED)) && !"false".equals(raw.get("autoIncoming"));
    boolean keepOriginal = !"false".equals(raw.get(KEY_KEEP_ORIGINAL));
    boolean uiLocalize = !"false".equals(raw.get(KEY_UI_LOCALIZE));
    boolean recallOriginal = !"false".equals(raw.get(KEY_RECALL_ORIGINAL));
    return new ConfigRecord(
        revision,
        ConfigStatus.OK,
        enabled,
        raw.get(KEY_ENGINE),
        raw.get(KEY_BASE_URL),
        raw.get(KEY_API_KEY),
        raw.get(KEY_MODEL),
        raw.get(KEY_CUSTOM_PROMPT),
        keepOriginal,
        raw.get(KEY_INCOMING_LANG),
        raw.get(KEY_OUTGOING_LANG),
        uiLocalize,
        recallOriginal,
        raw.get(KEY_MODEL_PROFILES),
        extras);
  }

  public Map<String, String> toRawMap() {
    Map<String, String> map = new LinkedHashMap<>(extras);
    map.put(KEY_ENABLED, enabled ? "true" : "false");
    map.put(KEY_ENGINE, engine);
    map.put(KEY_BASE_URL, baseUrl);
    map.put(KEY_API_KEY, apiKey);
    map.put(KEY_MODEL, model);
    map.put(KEY_CUSTOM_PROMPT, customPrompt);
    map.put(KEY_KEEP_ORIGINAL, inputKeepOriginal ? "true" : "false");
    map.put(KEY_INCOMING_LANG, incomingTargetLang);
    map.put(KEY_OUTGOING_LANG, outgoingTargetLang);
    map.put(KEY_UI_LOCALIZE, uiLocalize ? "true" : "false");
    map.put(KEY_RECALL_ORIGINAL, recallOriginal ? "true" : "false");
    if (!modelProfilesJson.isEmpty()) {
      map.put(KEY_MODEL_PROFILES, modelProfilesJson);
    }
    return map;
  }

  public ConfigSnapshot toSnapshot(String modulePackage, ConfigSnapshot secondaryAi) {
    return new ConfigSnapshot(modulePackage, engine, baseUrl, apiKey, model, customPrompt, secondaryAi);
  }

  public boolean isUsable() {
    return status == ConfigStatus.OK;
  }

  /** Safe summary for diagnostics: never exposes apiKey or modelProfiles contents. */
  public String toSafeSummary() {
    return "rev=" + revision
        + " status=" + status
        + " enabled=" + enabled
        + " engine=" + engine
        + " hasKey=" + (!apiKey.isEmpty())
        + " hasProfiles=" + (!modelProfilesJson.isEmpty())
        + " in=" + incomingTargetLang
        + " out=" + outgoingTargetLang
        + " extras=" + extras.size();
  }

  private static boolean isKnownKey(String key) {
    return KEY_ENABLED.equals(key)
        || "autoIncoming".equals(key)
        || KEY_ENGINE.equals(key)
        || KEY_BASE_URL.equals(key)
        || KEY_API_KEY.equals(key)
        || KEY_MODEL.equals(key)
        || KEY_CUSTOM_PROMPT.equals(key)
        || KEY_KEEP_ORIGINAL.equals(key)
        || KEY_INCOMING_LANG.equals(key)
        || KEY_OUTGOING_LANG.equals(key)
        || KEY_UI_LOCALIZE.equals(key)
        || KEY_RECALL_ORIGINAL.equals(key)
        || KEY_MODEL_PROFILES.equals(key);
  }

  private static String nonNull(String value) {
    return value == null ? "" : value;
  }

  private static String nonEmptyOr(String value, String fallback) {
    return (value == null || value.isEmpty()) ? fallback : value;
  }
}
