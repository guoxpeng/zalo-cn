package com.zalocn;

import android.util.Log;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * [WXFY同步] 翻译路由：LRU 缓存 + 失败自动 failover。
 * 链：当前配置引擎 -> DeepSeek（模板里配了 key 才试）-> bing -> mymemory。
 * 与 LlmClient.translate 参数完全一致，调用点只替换类名即可。
 */
public final class TransRouter {

    private static final String TAG = "ZALO-ZH";
    private static final int CACHE_MAX = 128;
    private static final long TOTAL_DEADLINE_MS = 20000L;

    private static final LinkedHashMap<String, String> CACHE = new LinkedHashMap<String, String>(32, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > CACHE_MAX;
        }
    };

    private static volatile String lastRoute = "";
    // [WXFY同步] primaryRoute：只跑当前引擎的结果（"ok"=当前引擎成功，
    //   空=当前引擎失败，是靠 failover 才成功的）。测试按钮用它判断真假。
    private static volatile String primaryRoute = "";
    private static volatile String preferredEngine;
    private static volatile long preferredAt;
    private static volatile long lastDeadline;
    private static volatile String lastNetFp = "";
    private static volatile long lastNetCheck;

    private TransRouter() {
    }

    public static String lastRoute() {
        return lastRoute;
    }

    public static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
        }
        lastRoute = "";
        // 清缓存时也要忘掉"上次成功的引擎"，否则换引擎后还会先试旧引擎
        preferredEngine = null;
        preferredAt = 0;
        primaryRoute = "";
    }

    /** 用系统 net.dnschange 属性判断网络切换; 变了清缓存并重置IP池(无权限依赖) */
    private static void checkNetworkChange(TranslateConfig cfg) {
        try {
            String fp;
            try {
                fp = (String) Class.forName("android.os.SystemProperties")
                        .getMethod("get", String.class, String.class)
                        .invoke(null, "net.dnschange", "");
            } catch (Throwable e) {
                fp = System.getProperty("net.dnschange", "");
            }
            if (fp == null || fp.length() == 0) return;
            String prev = lastNetFp;
            lastNetFp = fp;
            if (prev.length() > 0 && !prev.equals(fp)) {
                Log.i(TAG, "network changed (dnschange " + prev + " -> " + fp + "), clear cache + reset ipv4");
                clearCache();
                Ipv4Fallback.resetOnNetworkChange();
                clearJavaDnsCache();
            }
        } catch (Throwable t) {
            // 探测失败不影响翻译
        }
    }

    /** 清 Java 层 InetAddress 缓存(切网后旧IP会残留), 反射兼容各 Android 版本 */
    private static void clearJavaDnsCache() {
        try {
            Class<?> addrCls = Class.forName("java.net.InetAddress");
            java.lang.reflect.Field cacheF = addrCls.getDeclaredField("addressCache");
            cacheF.setAccessible(true);
            Object cache = cacheF.get(null);
            java.lang.reflect.Field mapF = cache.getClass().getDeclaredField("map");
            mapF.setAccessible(true);
            ((java.util.Map<?, ?>) mapF.get(cache)).clear();
            Log.i(TAG, "java dns cache cleared");
        } catch (Throwable t) {
            try {
                System.setProperty("networkaddress.cache.ttl", "0");
            } catch (Throwable ignored) {}
        }
    }

    public static int cacheSize() {
        synchronized (CACHE) {
            return CACHE.size();
        }
    }

    public static String translate(TranslateConfig cfg, String text, String from, String to, String ctx) {
        if (cfg == null || text == null || text.trim().length() == 0) {
            return null;
        }
        String key = key(cfg, from, to, text);
        synchronized (CACHE) {
            String hit = CACHE.get(key);
            if (hit != null) {
                lastRoute = "cache";
                return hit;
            }
        }
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastNetCheck > 3000L) {
            lastNetCheck = nowMs;
            checkNetworkChange(cfg);
        }
        final long deadline = nowMs + TOTAL_DEADLINE_MS;
        lastDeadline = deadline;

        String primary = engineOf(cfg);
        String r = attempt(cfg, text, from, to, ctx, primary);
        if (usable(r)) {
            return done(key, r, primary == null ? "ai" : primary, text);
        }

        if (System.currentTimeMillis() >= deadline) { lastRoute = "timeout"; return null; }
        String preferred = preferredEngine;
        if (preferred != null && System.currentTimeMillis() - preferredAt < 300000L
                && !preferred.equals(primary)) {
            if ("deepseek".equals(preferred)) {
                TranslateConfig dsCfg = deepSeekProfile(cfg);
                if (dsCfg != null) {
                    r = attempt(dsCfg, text, from, to, ctx, "ai");
                    if (usable(r)) {
                        return done(key, r, "deepseek", text);
                    }
                }
            } else {
                r = attempt(cfg, text, from, to, ctx, preferred);
                if (usable(r)) {
                    return done(key, r, preferred, text);
                }
            }
        }

        if (System.currentTimeMillis() >= deadline) { lastRoute = "timeout"; return null; }
        TranslateConfig ds = deepSeekProfile(cfg);
        if (ds != null) {
            r = attempt(ds, text, from, to, ctx, "ai");
            if (usable(r)) {
                return done(key, r, "deepseek", text);
            }
        }

        String[] free = {"bing", "mymemory"};
        for (int i = 0; i < free.length; i++) {
            if (System.currentTimeMillis() >= deadline) { lastRoute = "timeout"; return null; }
            r = attempt(cfg, text, from, to, ctx, free[i]);
            if (usable(r)) {
                return done(key, r, free[i], text);
            }
        }
        Log.w(TAG, "translate failed on all routes: primary=" + primary);
        lastRoute = "fail";
        return null;
    }

    /**
     * 只用当前配置的引擎翻译一次，不做任何 failover。
     *
     * 【为什么必须有这个方法】
     * translate() 带了 failover 链：当前引擎失败会依次试 DeepSeek / bing / mymemory。
     * 所以「测试当前 API」用 translate() 时，即使你的 API 完全没配好，
     * 只要免费引擎能通，测试就会显示「当前配置能用」—— 测的根本不是你的 API，是假的。
     * 测试按钮必须用这个方法，才能如实反映「当前模板能不能用」。
     */
    public static String translatePrimaryOnly(TranslateConfig cfg, String text, String from, String to, String ctx) {
        if (cfg == null || text == null || text.trim().length() == 0) {
            return null;
        }
        primaryRoute = "";
        long deadline = System.currentTimeMillis() + TOTAL_DEADLINE_MS;
        long savedDeadline = lastDeadline;
        lastDeadline = deadline;
        try {
            String engine = engineOf(cfg);
            String r = attempt(cfg, text, from, to, ctx, engine);
            if (usable(r)) {
                primaryRoute = engine == null ? "ai" : engine;
                lastRoute = primaryRoute;
                return r.trim();
            }
            primaryRoute = "fail";
            lastRoute = "fail";
            return null;
        } finally {
            lastDeadline = savedDeadline;
        }
    }

    /** 当前引擎测试结果："ok" 表示当前引擎成功；空表示失败（走了 failover 才成功）。 */
    public static String primaryRoute() {
        return primaryRoute;
    }

    private static String done(String key, String value, String route, String original) {
        String v = value.trim();
        v = stripEcho(v, original);
        synchronized (CACHE) {
            CACHE.put(key, v);
        }
        preferredEngine = route;
        preferredAt = System.currentTimeMillis();
        lastRoute = route;
        Log.i(TAG, "route=" + route + " len=" + v.length() + " cache=" + cacheSize());
        return v;
    }

    /**
     * 译文若以「原文 + 明确双语分隔符」开头（部分引擎如 bilibili Index-Translate 会这样返回），
     * 去掉原文前缀只留译文。
     *
     * 只有在原文后紧跟 换行 / 全角冒号 / 半角冒号 时才剥离，且原文≥4字符、剩余≥1字符，
     * 避免把 "iPhone 苹果手机"、"apple"、"OK，好的" 这类合法译文误删。
     *
     * ⚠ 与 WXFY 的 com.weixinfy.TransRouter.stripEcho 保持一致（逻辑母版 = WXFY）。
     */
    private static String stripEcho(String translated, String original) {
        if (translated == null || original == null) return translated;
        String o = original.trim();
        String t = translated.trim();
        if (o.length() < 4 || t.length() <= o.length()) return translated;
        if (t.equals(o)) return t;
        if (!t.startsWith(o)) return translated;
        char sep = t.charAt(o.length());
        if (sep != '\n' && sep != '\r' && sep != ':' && sep != '\uFF1A') return translated;
        String rest = t.substring(o.length()).trim();
        while (rest.length() > 0) {
            char c = rest.charAt(0);
            if (c == '\n' || c == '\r' || c == ':' || c == '\uFF1A' || c == ' ' || c == '\t') {
                rest = rest.substring(1).trim();
            } else {
                break;
            }
        }
        if (rest.length() > 0 && !rest.equals(o)) return rest;
        return translated;
    }

    private static String attempt(TranslateConfig cfg, String text, String from, String to, String ctx, String engine) {
        try {
            if (engine == null || "ai".equals(engine)) {
                if (cfg == null || !cfg.hasApi()) {
                    return null;
                }
                String r = LlmClient.translate(cfg, text, from, to, ctx);
                if (r == null || r.trim().length() == 0) {
                    // AI 引擎失败时也走 IPv4 兜底（bilibili Index-Translate 场景：
                    // 蜂窝 DNS 只给 AAAA、IPv6 出口不通时，用内置 IPv4 直连）
                    String lastErr = LlmClient.lastError;
                    if (System.currentTimeMillis() >= lastDeadline) { lastRoute = "timeout"; return null; }
                    Log.w(TAG, "primary ai failed (" + lastErr + "), try ipv4 fallback");
                    r = Ipv4Fallback.translate(cfg, text, from, to, ctx);
                    if (r != null && r.trim().length() > 0) {
                        lastRoute = "ipv4";
                        return r;
                    }
                }
                return r;
            }
            // FreeTranslateClient 签名: translate(String engine, String text, String fromLang, String toLang)
            return FreeTranslateClient.translate(engine, text, from, to);
        } catch (Throwable t) {
            Log.w(TAG, "engine " + engine + " fail: " + t);
            return null;
        }
    }

    private static String engineOf(TranslateConfig cfg) {
        if (cfg == null || cfg.engine == null || cfg.engine.length() == 0) {
            return "ai";
        }
        return cfg.engine;
    }

    /**
     * 找 DeepSeek 模板（含 key）作为 failover 兜底。
     * ⚠ 不能用 ModelProfile.load(null)：它会走 TranslateConfig.openPrefs(null) ->
     *   ctx.getSharedPreferences -> NPE，被 catch 吞掉后这里永远返回 null，
     *   DeepSeek failover 形同虚设。
     * 改为直接读 prefs 文件里的 modelProfiles JSON（TranslateConfig 已有同类解析逻辑）。
     */
    private static TranslateConfig deepSeekProfile(TranslateConfig cfg) {
        try {
            java.util.List<ModelProfile> ps = loadProfilesFromPrefs();
            Log.i(TAG, "deepSeekProfile: profiles loaded from prefs = " + ps.size());
            for (ModelProfile p : ps) {
                if (p == null) continue;
                if (!"DeepSeek".equals(p.name) && !isDeepSeekUrl(p.baseUrl)) continue;
                if (p.apiKey == null || p.apiKey.length() == 0) continue;
                TranslateConfig c = new TranslateConfig();
                c.baseUrl = p.baseUrl;
                c.apiKey = p.apiKey;
                c.model = p.model;
                c.engine = "ai";
                c.customPrompt = cfg == null ? null : cfg.customPrompt;
                return c;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** baseUrl 含 api.deepseek.com 就算 DeepSeek 模板（不依赖模板名，用户可改名）。 */
    private static boolean isDeepSeekUrl(String url) {
        return url != null && url.toLowerCase().indexOf("api.deepseek.com") >= 0;
    }

    /**
     * 从模块 prefs 里读 modelProfiles 列表。
     * 钩子侧（Zalo 进程）拿不到 Activity，但 TranslateConfig 内部有 XSharedPreferences，
     * 这里借用它把 modelProfiles 原始 JSON 读出来。
     */
    private static java.util.List<ModelProfile> loadProfilesFromPrefs() {
        java.util.List<ModelProfile> out = new java.util.ArrayList<ModelProfile>();
        try {
            String json = readRawModelProfiles();
            Log.i(TAG, "loadProfilesFromPrefs: raw modelProfiles len=" + (json == null ? -1 : json.length()));
            if (json == null || json.length() == 0) {
                return out;
            }
            org.json.JSONArray arr = new org.json.JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                ModelProfile p = new ModelProfile();
                p.name = o.optString("name", "");
                p.baseUrl = o.optString("baseUrl", "");
                p.apiKey = o.optString("apiKey", "");
                p.model = o.optString("model", "");
                p.engine = o.optString("engine", "ai");
                p.builtin = o.optBoolean("builtin", false);
                if (p.name.length() > 0) {
                    out.add(p);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "load profiles from prefs fail: " + t);
        }
        return out;
    }

    /**
     * 读原始 modelProfiles 字符串。
     *
     * 优先走 ConfigBridge 桥接（宿主进程能拿到的唯一途径，见 TranslateConfig.loadForHook 注释）；
     * 其次 XSharedPreferences（老框架有效）；都没有就返回 null。
     *
     * ⚠ 不再直接 new XSharedPreferences：Vector 上会抛 ClassNotFoundException，
     *   而且静态引用 Xposed API 会让设置页进程崩（见 ModLog 类说明）。
     */
    private static String readRawModelProfiles() {
        try {
            java.util.Map<String, String> viaBridge = HostConfigBridge.read();
            if (viaBridge != null) {
                String v = viaBridge.get("modelProfiles");
                if (v != null && v.length() > 0) {
                    return v;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Object xsp = TranslateConfig.newXsp();
            if (xsp == null) {
                return null;
            }
            String v = TranslateConfig.xspGetString(xsp, "modelProfiles", null);
            if (v != null && v.length() > 0) {
                return v;
            }
        } catch (Throwable t) {
            // XSharedPreferences 不可用（模块未在作用域内 / Vector 无此类）
        }
        return null;
    }

    private static boolean usable(String r) {
        return r != null && r.trim().length() > 0;
    }

    /**
     * 缓存 key：必须包含 customPrompt，否则用户改了提示词后
     * 仍会命中旧译文的缓存（提示词是全局共用的，改一次影响所有引擎）。
     */
    private static String key(TranslateConfig cfg, String from, String to, String text) {
        StringBuilder sb = new StringBuilder(64);
        sb.append(engineOf(cfg)).append('|');
        sb.append(cfg.baseUrl == null ? "" : cfg.baseUrl).append('|');
        sb.append(cfg.model == null ? "" : cfg.model).append('|');
        // customPrompt 必须进 key：提示词全局共用，改了之后不能命中旧译文缓存
        sb.append(cfg.customPrompt == null ? "" : cfg.customPrompt).append('|');
        sb.append(from).append('|').append(to).append('|');
        sb.append(text);
        return sb.toString();
    }
}
