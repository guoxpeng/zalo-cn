package com.translationandroid.compat;

import android.content.Context;
import com.translationandroid.http.OpenAiCompatibleHttp;
import com.translationandroid.network.AndroidNetworkMonitor;
import com.translationandroid.provider.FreeProviderClient;
import com.translationandroid.provider.IflytekProviderClient;
import com.translationandroid.telemetry.AndroidTelemetrySink;
import com.translationcore.engine.EchoStripper;
import com.translationcore.engine.TranslationEngine;
import com.translationcore.model.ConfigSnapshot;
import com.translationcore.model.ErrorKind;
import com.translationcore.model.NetworkSnapshot;
import com.translationcore.model.RouteId;
import com.translationcore.model.RoutePlan;
import com.translationcore.model.TranslationResult;
import com.translationcore.policy.HealthStore;
import com.translationcore.policy.RoutePolicy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared compatibility gateway connecting legacy static entry points to the refactored core.
 * Authoritative state is returned per request via TranslationResult.
 * Legacy String/null entry points use ThreadLocal isolation so concurrent worker threads cannot
 * overwrite each other's route or error.
 */
public final class LegacyGateway {
  private static final TranslationEngine ENGINE = new TranslationEngine(8, 24);
  private static final AndroidNetworkMonitor NETWORK = new AndroidNetworkMonitor();
  private static final AndroidTelemetrySink TELEMETRY = new AndroidTelemetrySink(NETWORK);
  private static final HealthStore HEALTH = new HealthStore();
  private static final AtomicLong PROBES = new AtomicLong();
  private static final ThreadLocal<String> THREAD_LAST_ROUTE = new ThreadLocal<>();
  private static final ThreadLocal<String> THREAD_LAST_ERROR = new ThreadLocal<>();
  private static final ThreadLocal<String> THREAD_PRIMARY_ROUTE = new ThreadLocal<>();
  /** Only updated by explicit single-request UI settings tests for legacy runOnUiThread readers. */
  private static volatile String legacyUiPrimaryRoute = "";

  private LegacyGateway() {}

  public static boolean prepareNetwork(Context ctx) {
    return NETWORK.remember(ctx);
  }

  public static void clearCache() {
    ENGINE.clearCache();
    HEALTH.clear();
    THREAD_LAST_ROUTE.remove();
    THREAD_LAST_ERROR.remove();
    THREAD_PRIMARY_ROUTE.remove();
    legacyUiPrimaryRoute = "";
  }

  public static int cacheSize() {
    return ENGINE.cacheSize();
  }

  public static String lastRoute() {
    String value = THREAD_LAST_ROUTE.get();
    return value == null ? "" : value;
  }

  public static String lastError() {
    return THREAD_LAST_ERROR.get();
  }

  public static String primaryRoute() {
    String value = THREAD_PRIMARY_ROUTE.get();
    if (value != null && !value.isEmpty()) {
      return value;
    }
    return legacyUiPrimaryRoute;
  }

  private static String digest(String... values) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      for (String value : values) {
        byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
        md.update((byte) (bytes.length >>> 24));
        md.update((byte) (bytes.length >>> 16));
        md.update((byte) (bytes.length >>> 8));
        md.update((byte) bytes.length);
        md.update(bytes);
      }
      StringBuilder out = new StringBuilder();
      for (byte b : md.digest()) {
        out.append(String.format(Locale.US, "%02x", b & 255));
      }
      return out.toString();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public static TranslationResult translateResult(
      ConfigSnapshot cfg,
      HostModuleBridge bridge,
      String text,
      String from,
      String to,
      String conversation) {
    if (cfg == null || text == null || text.trim().isEmpty()) {
      return new TranslationResult(null, "invalid_request", -1, false, 0L);
    }
    final String module = cfg.modulePackage;
    final String engine = cfg.engine;
    final boolean iflytekEngine = "iflytek".equals(engine);
    final String base = cfg.baseUrl;
    final String key = cfg.apiKey;
    final String model = cfg.model;
    final String prompt = cfg.customPrompt;
    final NetworkSnapshot net = NETWORK.snapshot();
    final String fingerprint = net.fingerprint;
    final String endpoint = iflytekEngine
        ? (base == null || base.trim().isEmpty() ? IflytekProviderClient.DEFAULT_ENDPOINT : base.trim())
        : new OpenAiCompatibleHttp.Spec(base, key, model, prompt, text, from, to, conversation, false).host();
    final boolean longText = text.length() > RoutePolicy.LONG_TEXT_CHAR_THRESHOLD;
    final boolean onCellular = net.cellular;
    final int textBytes = text.getBytes(StandardCharsets.UTF_8).length;
    final int contextBytes = conversation == null ? 0 : conversation.getBytes(StandardCharsets.UTF_8).length;
    final String healthKey = module + '|' + endpoint + '|' + fingerprint;
    final boolean recentWeak = HEALTH.isWeak(healthKey);
    final boolean memoryPreferred = (onCellular || recentWeak)
        && textBytes <= RoutePolicy.MYMEMORY_MAX_UTF8_BYTES
        && HEALTH.hasMemoryLease(healthKey);
    final String resolvedFrom = "auto".equals(from) ? "auto" : bridge.languageName(from);
    final String resolvedTo = bridge.languageName(to);
    final OpenAiCompatibleHttp.Spec spec = new OpenAiCompatibleHttp.Spec(
        base,
        key,
        model,
        prompt,
        text,
        resolvedFrom,
        resolvedTo,
        conversation,
        longText || (!"index-translate.bilibili.com".equalsIgnoreCase(endpoint) && "com.weixinfy".equals(module)));
    final boolean hedge = "ai".equals(engine) && spec.freeBilibili() && !longText && !onCellular;
    final OpenAiCompatibleHttp.ProgressListener progress = "com.weixinfy".equals(module)
        ? LegacyPanelProgress.observe(text, to)
        : null;
    final ConfigSnapshot secondary = !iflytekEngine && cfg.hasSecondaryAi() ? cfg.secondaryAi : null;
    final OpenAiCompatibleHttp.Spec secondarySpec = secondary == null
        ? null
        : new OpenAiCompatibleHttp.Spec(
            secondary.baseUrl,
            secondary.apiKey,
            secondary.model,
            prompt,
            text,
            spec.from,
            spec.to,
            conversation,
            true);
    TranslationEngine.Runner primary = "ai".equals(engine)
        ? attempt -> OpenAiCompatibleHttp.translate(spec, attempt, progress)
        : attempt -> runFreeProvider(bridge, engine, base, text, from, to, attempt);
    TranslationEngine.Runner twin = hedge
        ? attempt -> OpenAiCompatibleHttp.translate(spec.withStream(false), attempt, progress)
        : null;
    TranslationEngine.Runner deepseek = secondarySpec == null
        ? null
        : attempt -> OpenAiCompatibleHttp.translate(secondarySpec, attempt, progress);
    TranslationEngine.Runner bing = (iflytekEngine || "bing".equals(engine))
        ? null
        : attempt -> runFreeProvider(bridge, "bing", text, from, to, attempt);
    TranslationEngine.Runner memory = (iflytekEngine || "mymemory".equals(engine) || textBytes > RoutePolicy.MYMEMORY_MAX_UTF8_BYTES)
        ? null
        : attempt -> runFreeProvider(bridge, "mymemory", text, from, to, attempt);
    String cacheKey = digest(
        module,
        engine,
        base,
        key,
        model,
        prompt,
        text,
        from,
        to,
        conversation,
        secondarySpec == null ? "" : secondarySpec.base,
        secondarySpec == null ? "" : secondarySpec.key,
        secondarySpec == null ? "" : secondarySpec.model);
    final boolean weakIflytek = iflytekEngine && (onCellular || recentWeak);
    RoutePlan plan = iflytekEngine
        ? new RoutePlan(
            longText ? 18000L : (weakIflytek ? 9000L : 12000L),
            0L,
            0L,
            longText ? (weakIflytek ? 3000L : 5000L) : (weakIflytek ? 1000L : 2500L),
            longText ? (weakIflytek ? 4200L : 7000L) : (weakIflytek ? 1300L : 3500L),
            0L,
            weakIflytek ? "iflytek_bridge_weak" : "iflytek_bridge")
        : RoutePolicy.plan(
            onCellular,
            ("ai".equals(engine) && spec.freeBilibili()) || "google".equals(engine) || "google2".equals(engine),
            longText,
            recentWeak,
            secondarySpec != null,
            memoryPreferred && memory != null);
    TranslationResult result = ENGINE.translate(
        cacheKey,
        plan,
        primary,
        twin,
        deepseek,
        bing,
        memory,
        ev -> HEALTH.observeOutcome(healthKey, ev.event, ev.route, ev.elapsedMs),
        ev -> {
          String routeHost = ev.route == 2 && secondarySpec != null
              ? secondarySpec.host()
              : ev.route == 3 ? "www.bing.com"
              : ev.route == 4 ? "api.mymemory.translated.net"
              : endpoint;
          TELEMETRY.trace(module, ev.requestId, ev.event, ev.route, ev.elapsedMs, routeHost, fingerprint);
          if ("start".equals(ev.event)) {
            TELEMETRY.trace(
                module,
                ev.requestId,
                "policy_" + (onCellular ? "cell" : "other")
                    + "_" + (memoryPreferred ? "warm" : "cold")
                    + "_bytes" + textBytes
                    + "_ctx" + contextBytes,
                -1,
                ev.elapsedMs,
                endpoint,
                fingerprint);
          }
        });
    RouteId routeId = result.routeId;
    String routeLabel = result.text == null || routeId == null ? "fail" : routeId.labelForEngine(engine);
    String userError = result.error == null ? null : ErrorKind.userMessage(result.error);
    THREAD_LAST_ROUTE.set(routeLabel);
    THREAD_LAST_ERROR.set(userError);
    // Keep writing legacy static field solely for non-patched callers (e.g. KeyboardEntryHook) until S4/S5.
    bridge.writeLastError(userError);
    if (result.text == null) {
      return result;
    }
    return new TranslationResult(
        EchoStripper.strip(result.text, text),
        null,
        result.route,
        result.fromCache,
        result.elapsedMs);
  }

  public static String translate(
      ConfigSnapshot cfg,
      HostModuleBridge bridge,
      String text,
      String from,
      String to,
      String conversation) {
    TranslationResult result = translateResult(cfg, bridge, text, from, to, conversation);
    return result.text;
  }

  private static String runFreeProvider(
      HostModuleBridge bridge,
      String engine,
      String endpoint,
      String text,
      String from,
      String to,
      com.translationcore.port.AttemptContext attempt) throws Exception {
    if ("iflytek".equals(engine)) {
      return IflytekProviderClient.translate(NETWORK.context(), endpoint, text, from, to, attempt, true);
    }
    if ("bing".equals(engine) || "mymemory".equals(engine) || "google".equals(engine) || "google2".equals(engine)) {
      return FreeProviderClient.translate(engine, text, from, to, attempt);
    }
    return bridge.callFreeEngine(engine, text, from, to, attempt);
  }

  private static String runFreeProvider(
      HostModuleBridge bridge,
      String engine,
      String text,
      String from,
      String to,
      com.translationcore.port.AttemptContext attempt) throws Exception {
    return runFreeProvider(bridge, engine, "", text, from, to, attempt);
  }

  public static TranslationResult translatePrimaryOnlyResult(
      ConfigSnapshot cfg,
      HostModuleBridge bridge,
      String text,
      String from,
      String to,
      String conversation) {
    if (cfg == null || text == null || text.trim().isEmpty()) {
      return new TranslationResult(null, "invalid_request", -1, false, 0L);
    }
    String engine = cfg.engine;
    OpenAiCompatibleHttp.Spec spec = new OpenAiCompatibleHttp.Spec(
        cfg.baseUrl,
        cfg.apiKey,
        cfg.model,
        cfg.customPrompt,
        text,
        "auto".equals(from) ? "auto" : bridge.languageName(from),
        bridge.languageName(to),
        conversation,
        true).testingTransport();
    TranslationResult result = ENGINE.translate(
        "strict-" + PROBES.incrementAndGet(),
        new RoutePlan(RoutePolicy.PROBE_BUDGET_MS, 0L, 0L, 0L),
        "ai".equals(engine)
            ? attempt -> OpenAiCompatibleHttp.translate(spec, attempt, null)
            : attempt -> runFreeProvider(bridge, engine, cfg.baseUrl, text, from, to, attempt),
        null,
        null,
        null,
        ev -> TELEMETRY.trace(
            cfg.modulePackage,
            ev.requestId,
            ev.event,
            ev.route,
            ev.elapsedMs,
            spec.host(),
            NETWORK.snapshot().fingerprint));
    String routeLabel = result.text == null ? "fail" : engine;
    String userError = result.error == null ? null : ErrorKind.userMessage(result.error);
    THREAD_PRIMARY_ROUTE.set(routeLabel);
    THREAD_LAST_ROUTE.set(routeLabel);
    THREAD_LAST_ERROR.set(userError);
    // Preserve cross-thread runOnUiThread visibility for legacy settings screens until S4/S5.
    legacyUiPrimaryRoute = routeLabel;
    bridge.writeLastError(userError);
    return result;
  }

  public static String translatePrimaryOnly(
      ConfigSnapshot cfg,
      HostModuleBridge bridge,
      String text,
      String from,
      String to,
      String conversation) {
    return translatePrimaryOnlyResult(cfg, bridge, text, from, to, conversation).text;
  }

  /** Settings API test: single uncached request to the exact selected endpoint. */
  public static String probe(
      String base,
      String key,
      String model,
      String prompt,
      String text,
      String from,
      String to) throws Exception {
    String id = "probe-" + PROBES.incrementAndGet();
    OpenAiCompatibleHttp.Spec spec = new OpenAiCompatibleHttp.Spec(
        base, key, model, prompt, text, from, to, "", true).testingTransport();
    TranslationResult result = ENGINE.translate(
        id,
        new RoutePlan(RoutePolicy.PROBE_BUDGET_MS, 0L, 0L, 0L),
        attempt -> OpenAiCompatibleHttp.translate(spec, attempt, null),
        null,
        null,
        null,
        ev -> TELEMETRY.trace(
            "api-test",
            ev.requestId,
            ev.event,
            ev.route,
            ev.elapsedMs,
            spec.host(),
            NETWORK.snapshot().fingerprint));
    if (result.text == null) {
      throw new IOException(
          result.error != null && result.error.startsWith("http_")
              ? "HTTP " + result.error.substring(5)
              : "接口返回未完成：" + ErrorKind.userMessage(result.error));
    }
    return result.text;
  }
}
