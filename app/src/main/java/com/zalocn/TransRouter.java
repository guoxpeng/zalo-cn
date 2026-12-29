package com.zalocn;

import com.translationandroid.compat.HostModuleBridge;
import com.translationandroid.compat.LegacyGateway;
import com.translationcore.model.ConfigSnapshot;
import com.translationcore.port.AttemptContext;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Clean source-built facade replacing legacy TransRouter.
 * Reads optional DeepSeek backup profile directly without reflection and delegates all scheduling
 * to shared TranslationEngine / LegacyGateway.
 */
public final class TransRouter {
  private static final String MODULE_PKG = "com.zalocn";
  private static final HostModuleBridge BRIDGE = new HostModuleBridge() {
    @Override
    public String languageName(String code) {
      try {
        return TranslateConfig.targetLangName(code);
      } catch (Throwable ignored) {
        return code;
      }
    }

    @Override
    public void writeLastError(String userMessage) {
      LlmClient.lastError = userMessage;
    }

    @Override
    public String callFreeEngine(String engine, String text, String from, String to, AttemptContext attempt)
        throws Exception {
      attempt.check();
      return FreeTranslateClient.translate(engine, text, from, to);
    }
  };

  private TransRouter() {}

  public static String lastRoute() {
    return LegacyGateway.lastRoute();
  }

  public static String primaryRoute() {
    return LegacyGateway.primaryRoute();
  }

  public static void clearCache() {
    LegacyGateway.clearCache();
  }

  public static int cacheSize() {
    return LegacyGateway.cacheSize();
  }

  public static String translate(
      TranslateConfig cfg, String text, String from, String to, String conversation) {
    return LegacyGateway.translate(snapshot(cfg, true), BRIDGE, text, from, to, conversation);
  }

  public static com.translationcore.model.TranslationResult translatePrimaryOnlyResult(
      TranslateConfig cfg, String text, String from, String to, String conversation) {
    return LegacyGateway.translatePrimaryOnlyResult(snapshot(cfg, false), BRIDGE, text, from, to, conversation);
  }

  public static String translatePrimaryOnly(
      TranslateConfig cfg, String text, String from, String to, String conversation) {
    return LegacyGateway.translatePrimaryOnly(snapshot(cfg, false), BRIDGE, text, from, to, conversation);
  }

  private static ConfigSnapshot snapshot(TranslateConfig cfg, boolean includeSecondary) {
    if (cfg == null) {
      return null;
    }
    ConfigSnapshot secondary = includeSecondary ? findDeepSeekProfile(cfg) : null;
    return new ConfigSnapshot(MODULE_PKG, cfg.engine, cfg.baseUrl, cfg.apiKey, cfg.model, cfg.customPrompt, secondary);
  }

  private static ConfigSnapshot findDeepSeekProfile(TranslateConfig primary) {
    try {
      String raw = readRawModelProfiles();
      if (raw == null || raw.isEmpty()) {
        return null;
      }
      JSONArray arr = new JSONArray(raw);
      String primaryUrl = primary.baseUrl == null ? "" : primary.baseUrl;
      for (int i = 0; i < arr.length(); i++) {
        JSONObject obj = arr.optJSONObject(i);
        if (obj == null) continue;
        String name = obj.optString("name", "");
        String url = obj.optString("baseUrl", "");
        String key = obj.optString("apiKey", "");
        String model = obj.optString("model", "");
        if (("DeepSeek".equals(name) || url.toLowerCase().contains("api.deepseek.com"))
            && !key.isEmpty()
            && !url.equals(primaryUrl)) {
          return new ConfigSnapshot(MODULE_PKG, "ai", url, key, model, primary.customPrompt, null);
        }
      }
    } catch (Throwable ignored) {
    }
    return null;
  }

  private static String readRawModelProfiles() {
    try {
      Map<String, String> map = HostConfigBridge.read();
      if (map != null) {
        String s = map.get("modelProfiles");
        if (s != null && !s.isEmpty()) {
          return s;
        }
      }
    } catch (Throwable ignored) {
    }
    try {
      Object xsp = TranslateConfig.newXsp();
      if (xsp != null) {
        String s = TranslateConfig.xspGetString(xsp, "modelProfiles", null);
        if (s != null && !s.isEmpty()) {
          return s;
        }
      }
    } catch (Throwable ignored) {
    }
    return null;
  }
}
