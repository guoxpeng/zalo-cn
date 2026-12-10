package com.zalocn;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.util.HashMap;
import java.util.Map;


/**
 * 翻译功能配置（自定义大模型 API 等）。
 *
 * 两个进程各管一头：
 * - 设置界面（模块自身进程 com.zalocn）：用 SharedPreferences 写配置，
 *   必须走 MODE_WORLD_READABLE（openPrefs）。LSPosed 新版
 *   XSharedPreferences（xposedsharedprefs）只有在模块自己用这个模式
 *   打开时，才把文件重定向到它管理的目录并放行，Zalo 进程才能读到；
 *   MODE_PRIVATE 写出来的文件对 Zalo 的 UID 不可读，Zalo 侧只会拿到
 *   默认配置（无 API key、不翻译）。
 * - Hook（Zalo 进程 com.zing.zalo）：走 LSPosed API 93+ 的 XSharedPreferences
 *   读模块配置（Manifest 声明 xposedsharedprefs 后，LSPosed 把模块 prefs
 *   重定向到共享位置，仅 Zalo 进程可读，普通 App 读不到）。
 *
 * 隐私：配置存在模块自身 prefs 里，LSPosed 重定向后仅 Zalo 进程可读；
 * API 密钥只发往用户自己填的 API 地址，不发往任何其他地方。全部收到的
 * 消息与上下文都会发到你填的 API 地址——用中转服务的话，中转方能看到
 * 所有聊天内容。
 *
 * 兼容回退：老设备/老 LSPosed 上 XSharedPreferences 不可用时，尽力用旧
 * 硬编码路径 /data/data/com.zalocn/shared_prefs/zalocn_translate.xml
 * 直接解析（安卓 16 上该路径会被 SELinux 拦，表现为 load config fail，
 * 此时必须升级 LSPosed 到支持 xposedsharedprefs 的版本）。
 *
 * 配置项全部由用户自己在设置界面填（API 地址、密钥、模型），模块不内置任何密钥。
 */
public class TranslateConfig {

    static final String TAG = "[ZALO-ZH]";

    /**
     * 设置界面进程里不一定存在 XposedBridge（模块 APP 单独启动时没有被框架注入），
     * 直接调用会抛 NoClassDefFoundError 导致设置界面闪退，这里兜底退回 android.util.Log。
     *
     * ⚠ 绝对不能改成「把 Xposed API 的 stub 打进 APK」来兜底：
     *   Vector 会判定「模块自带 Xposed API」并拒绝加载整个模块。
     *   见 ModLog 类的说明。
     */
    static void logSafe(String msg) {
        ModLog.w("ZALO-ZH", msg);
    }
    static final String PREFS_NAME = "zalocn_translate";
    /** 旧跨进程路径（仅作尽力回退；安卓 16 上 SELinux 会拦）。 */
    static final String PREFS_FILE = "/data/data/com.zalocn/shared_prefs/zalocn_translate.xml";

    /** 默认 API 地址（OpenAI 兼容接口根路径，不带 /chat/completions）。 */
    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    /** 默认模型（用户可在设置里改成自己的模型名）。 */
    public static final String DEFAULT_MODEL = "gpt-4o-mini";

    public String baseUrl = DEFAULT_BASE_URL;
    public String apiKey = "";
    public String model = DEFAULT_MODEL;
    /**
     * 当前生效的翻译引擎："ai" = 走上面这套大模型 API（OpenAI 兼容）；
     * "google" / "google2" / "bing" / "mymemory" = 免费网页翻译引擎
     * （FreeTranslateClient，不用密钥、不读上面三项）。
     */
    public String engine = "ai";
    /** 信息自动翻译：收到的消息自动翻（目标语见 incomingTargetLang）。 */
    public boolean enabled = true;
    /** 自定义翻译提示词：追加到每次翻译的系统提示词后（如地名按越南官方译名、
     *  不要直译人名地名）。空 = 不用。 */
    public String customPrompt = "";
    /** 输入框“译”按钮：保留原文发送（中文一行 + 译文一行）。关 = 只填译文。 */
    public boolean inputKeepOriginal = true;

    /** 接收翻译的目标语言代码（面板“默认译文语言”），默认 "zh" 中文。 */
    public String incomingTargetLang = "zh";

    /** 输入框“译”按钮的默认翻译语言代码（面板“‘译’按钮默认翻译”），默认 "vi" 越南语。 */
    public String outgoingTargetLang = "vi";

    /** 界面汉化：Zalo 界面文字显示中文。关 = 保持越文原样（消息翻译不受影响）。
     * 默认开（模块原来的汉化功能一直是开着的，老用户升级后行为不变）。 */
    public boolean uiLocalize = true;

    /** 接收翻译可选的目标语言：{代码, 显示名}。代码也是 LLM 提示词与 p7g/o7g 的键。 */
    public static final String[][] TARGET_LANGS = {
            {"zh", "中文"}, {"en", "英语"}, {"th", "泰语"}, {"lo", "老挝语"},
            {"km", "高棉语"}, {"my", "缅甸语"}, {"ms", "马来语"}, {"id", "印尼语"},
            {"ja", "日语"}, {"ko", "韩语"}, {"vi", "越南语"}
    };

    /** 语言代码 -> 显示名（LLM 提示词用），未知代码默认中文。 */
    public static String targetLangName(String code) {
        if (code != null) {
            for (String[] pair : TARGET_LANGS) {
                if (pair[0].equals(code)) {
                    return pair[1];
                }
            }
        }
        return "中文";
    }

    // ---- Zalo 进程侧：缓存 ----
    private static volatile TranslateConfig cached;
    private static volatile long cachedMtime = -1;
    /**
     * XSharedPreferences 实例（Zalo 进程侧读配置用）。
     *
     * ⚠ 类型声明为 Object 而不是 XSharedPreferences：
     *   本类同时运行在「设置页进程」和「Zalo 进程」。设置页进程没有 Xposed 框架，
     *   若字段类型写成 XSharedPreferences，类加载时就要解析该类型 →
     *   NoClassDefFoundError → 设置页闪退。声明成 Object 就只在真正用到的
     *   Zalo 进程里通过反射访问，不产生静态引用。
     */
    private static volatile Object xsp;
    private static volatile boolean xspTried = false;
    private static volatile boolean xspLogged = false;

    static TranslateConfig copyOf(TranslateConfig src) {
        TranslateConfig c = new TranslateConfig();
        c.baseUrl = src.baseUrl;
        c.apiKey = src.apiKey;
        c.model = src.model;
        c.engine = src.engine;
        c.enabled = src.enabled;
        c.customPrompt = src.customPrompt;
        c.inputKeepOriginal = src.inputKeepOriginal;
        c.incomingTargetLang = src.incomingTargetLang;
        c.outgoingTargetLang = src.outgoingTargetLang;
        c.uiLocalize = src.uiLocalize;
        return c;
    }

    /** 强制重读配置（不走缓存；“译”按钮、测试按钮这类用户主动操作用，保证读到最新保存值）。 */
    /**
     * 强制重读配置。
     *
     * ⚠ 卡死事故复盘：旧版在这里把 cached 清空并同步走桥接，
     *   而 MessageHook.onBeforeSetMessage（UI 线程 setText hook）每次渲染消息都调它，
     *   导致每条消息都阻塞 UI 线程最多 900ms —— Zalo 界面卡死。
     *   现在：cached 由 HostConfigBridge 内部按有效期管理，
     *   这里不再清缓存、也不再触发同步跨进程调用。
     */
    public static TranslateConfig loadForHookFresh() {
        try {
            if (!xspTried) {
                loadForHook(); // 还没建过 xsp：先走一次正常加载把它建起来
            }
            if (xsp != null) {
                xspReload(xsp);
                cached = fromXsp(xsp);
                cachedMtime = -1;
                return cached;
            }
            return loadForHook();
        } catch (Throwable t) {
            return cached != null ? cached : new TranslateConfig();
        }
    }

    /**
     * Zalo 进程侧读取配置（XSharedPreferences + hasFileChanged/reload 缓存）。
     *
     * XSharedPreferences 全部走反射：
     *   · 设置页进程里这个类不存在，必须保证本类被加载时不触发 NoClassDefFoundError；
     *   · 老版本框架可能没有 getAll()，需要逐键兜底。
     */
    public static TranslateConfig loadForHook() {
        try {
            // ① 首选：ConfigBridge 跨进程桥接。
            //   Vector 的 legacy 桥把 Xposed 框架类放在框架自己的 ClassLoader 里，
            //   模块代码 Class.forName("de.robv.android.xposed.XSharedPreferences") 会抛
            //   ClassNotFoundException，XSharedPreferences 这条路在 Vector 上根本走不通。
            //   而 /data/misc/<uuid>/prefs/ 是 700 root，宿主进程也读不了。
            //   所以真正能拿到用户配置的唯一途径是问模块进程（ConfigBridge）。
            Map<String, String> viaBridge = HostConfigBridge.read();
            Log.i(TAG, "loadForHook: bridge keys=" + (viaBridge == null ? -1 : viaBridge.size())
                    + " hostCtx=" + (HostContext.get() != null));
            if (viaBridge != null && !viaBridge.isEmpty()) {
                cached = fromMap(viaBridge);
                cachedMtime = -1;
                return cached;
            }

            // ② LSPosed 上的 XSharedPreferences（老框架/其它框架下有效）。
            if (!xspTried) {
                xspTried = true;
                try {
                    xsp = newXsp();
                } catch (Throwable t) {
                    logSafe(TAG + " XSharedPreferences unavailable: " + t);
                    xsp = null;
                }
            }
            if (xsp != null) {
                try {
                    if (cached == null || xspHasFileChanged(xsp)) {
                        xspReload(xsp);
                        cached = fromXsp(xsp);
                        cachedMtime = -1;
                    }
                    return cached;
                } catch (Throwable t) {
                    if (!xspLogged) {
                        xspLogged = true;
                        logSafe(TAG + " XSharedPreferences read fail: " + t);
                    }
                    xsp = null;
                }
            }

            // ③ 尽力回退：旧硬编码路径直接解析（安卓 16 上会被 SELinux 拦）。
            File f = new File(PREFS_FILE);
            long mtime = f.exists() ? f.lastModified() : -1;
            if (cached != null && mtime == cachedMtime) {
                return cached;
            }
            TranslateConfig cfg = new TranslateConfig();
            if (f.exists()) {
                Map<String, String> kv = readPrefsXml(f);
                cfg = fromMap(kv);
            }
            cached = cfg;
            cachedMtime = mtime;
            return cfg;
        } catch (Throwable t) {
            logSafe(TAG + " load config fail: " + t);
            return cached != null ? cached : new TranslateConfig();
        }
    }

    /**
     * 从 XSharedPreferences 的全部键值构造配置（全部反射调用）。
     */
    private static TranslateConfig fromXsp(Object xsp) {
        Map<String, String> kv = new HashMap<String, String>();
        try {
            Object all = xspGetAll(xsp);
            if (all instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) all).entrySet()) {
                    Object v = e.getValue();
                    String k = String.valueOf(e.getKey());
                    if (v instanceof String) {
                        kv.put(k, (String) v);
                    } else if (v instanceof Boolean) {
                        kv.put(k, ((Boolean) v).booleanValue() ? "true" : "false");
                    } else if (v instanceof Number) {
                        kv.put(k, String.valueOf(v));
                    }
                }
                Log.i(TAG, "xsp read OK, keys=" + kv.size()
                        + " hasModelProfiles=" + kv.containsKey("modelProfiles")
                        + " modelProfilesLen=" + (kv.get("modelProfiles") == null ? -1 : kv.get("modelProfiles").length()));
                return fromMap(kv);
            }
        } catch (Throwable t) {
            logSafe(TAG + " xsp getAll fail: " + t);
        }
        // 兜底：老框架没有 getAll()，逐键读
        String[] keys = {"baseUrl", "apiKey", "model", "engine", "enabled", "autoIncoming",
                "customPrompt", "inputKeepOriginal", "incomingTargetLang", "outgoingTargetLang",
                "uiLocalize"};
        for (String k : keys) {
            try {
                String v = xspGetString(xsp, k, null);
                if (v != null) {
                    kv.put(k, v);
                }
            } catch (Throwable ignored) {
            }
        }
        return fromMap(kv);
    }

    // ---- XSharedPreferences 反射封装（避免静态引用 Xposed API）----

    static Class<?> xspClass() throws Exception {
        return Class.forName("de.robv.android.xposed.XSharedPreferences");
    }

    /**
     * 新建一个能读模块 prefs 的句柄。多路尝试，按可靠性排序：
     *
     * ① android.app.AndroidAppHelper.getSharedPreferencesForPackage(pkg, name, mode)
     *    —— Vector 提供的兼容层 API，它在框架自己的 ClassLoader 里 new
     *    XSharedPreferences，因此能拿到框架提供的实现。这是最可靠的一路。
     * ② 直接 new de.robv.android.xposed.XSharedPreferences
     *    —— 在 LSPosed 上可用；但在 Vector 上模块 ClassLoader 找不到该类
     *    （ClassNotFoundException: de.robv.android.xposed.XSharedPreferences），
     *    因为 Vector 把框架类放在了独立的 loader 里，没有暴露给模块。
     *
     * ⚠ 两路都失败时返回 null，调用方会落到「文件兜底」。
     *   而 /data/misc/<uuid>/prefs/<pkg>/ 对宿主进程不可读（/data/misc 是 700 root），
     *   /data/data/<pkg>/shared_prefs/ 又因为用了 MODE_WORLD_READABLE 而不存在，
     *   所以文件兜底实际上拿不到真实配置 —— 必须靠 ①②。
     */
    static Object newXsp() throws Exception {
        // ① Vector 兼容层
        try {
            Class<?> helper = Class.forName("android.app.AndroidAppHelper");
            java.lang.reflect.Method m = helper.getMethod(
                    "getSharedPreferencesForPackage",
                    String.class, String.class, int.class);
            Object sp = m.invoke(null, "com.zalocn", PREFS_NAME, 0 /* MODE_PRIVATE */);
            if (sp != null) {
                Log.i(TAG, "xsp via AndroidAppHelper OK");
                return sp;
            }
        } catch (Throwable t) {
            Log.i(TAG, "xsp via AndroidAppHelper fail: " + t);
        }
        // ② 直接 new XSharedPreferences
        Class<?> c = xspClass();
        java.lang.reflect.Constructor<?> ctor = c.getConstructor(String.class, String.class);
        Object o = ctor.newInstance("com.zalocn", PREFS_NAME);
        try {
            java.lang.reflect.Method reload = c.getMethod("reload");
            reload.invoke(o);
        } catch (Throwable ignored) {
        }
        Log.i(TAG, "xsp via XSharedPreferences OK");
        return o;
    }

    static void xspReload(Object xsp) {
        try {
            xspClass().getMethod("reload").invoke(xsp);
        } catch (Throwable t) {
            // SharedPreferences（AndroidAppHelper 那路）没有 reload()，忽略即可
        }
    }

    static boolean xspHasFileChanged(Object xsp) {
        try {
            Object r = xspClass().getMethod("hasFileChanged").invoke(xsp);
            return r instanceof Boolean && ((Boolean) r).booleanValue();
        } catch (Throwable t) {
            // 没有 hasFileChanged（SharedPreferences 那路）：一律当作「变了」，
            // 让上层重新读一遍。SharedPreferences 自身有缓存，风险可接受。
            return true;
        }
    }

    static Object xspGetAll(Object xsp) {
        try {
            if (xsp instanceof android.content.SharedPreferences) {
                return ((android.content.SharedPreferences) xsp).getAll();
            }
            return xspClass().getMethod("getAll").invoke(xsp);
        } catch (Throwable t) {
            return null;
        }
    }

    static String xspGetString(Object xsp, String key, String def) {
        try {
            if (xsp instanceof android.content.SharedPreferences) {
                return ((android.content.SharedPreferences) xsp).getString(key, def);
            }
            Object r = xspClass().getMethod("getString", String.class, String.class)
                    .invoke(xsp, key, def);
            return r instanceof String ? (String) r : def;
        } catch (Throwable t) {
            return def;
        }
    }

    /** 从字符串键值表构造配置（XSharedPreferences 与旧 XML 解析共用）。 */
    private static TranslateConfig fromMap(Map<String, String> kv) {
        TranslateConfig cfg = new TranslateConfig();
        cfg.baseUrl = nonEmpty(kv.get("baseUrl"), DEFAULT_BASE_URL);
        cfg.apiKey = nonEmpty(kv.get("apiKey"), "");
        cfg.model = nonEmpty(kv.get("model"), DEFAULT_MODEL);
        cfg.engine = nonEmpty(kv.get("engine"), "ai");
        cfg.enabled = !"false".equals(kv.get("enabled"))
                && !"false".equals(kv.get("autoIncoming")); // 旧版双开关合并：任一关过即关
        cfg.customPrompt = nonEmpty(kv.get("customPrompt"), "");
        cfg.inputKeepOriginal = !"false".equals(kv.get("inputKeepOriginal"));
        cfg.incomingTargetLang = nonEmpty(kv.get("incomingTargetLang"), "zh");
        cfg.outgoingTargetLang = nonEmpty(kv.get("outgoingTargetLang"), "vi");
        cfg.uiLocalize = !"false".equals(kv.get("uiLocalize"));
        return cfg;
    }

    /** 设置界面进程侧读取（直接走 SharedPreferences）。 */
    public static TranslateConfig loadForSettings(Context ctx) {
        TranslateConfig cfg = new TranslateConfig();
        try {
            SharedPreferences sp = openPrefs(ctx);
            cfg.baseUrl = nonEmpty(sp.getString("baseUrl", null), DEFAULT_BASE_URL);
            cfg.apiKey = nonEmpty(sp.getString("apiKey", null), "");
            cfg.model = nonEmpty(sp.getString("model", null), DEFAULT_MODEL);
            cfg.engine = nonEmpty(sp.getString("engine", null), "ai");
            cfg.enabled = sp.getBoolean("enabled", true)
                    && sp.getBoolean("autoIncoming", true); // 旧版双开关合并：任一关过即关
            cfg.customPrompt = nonEmpty(sp.getString("customPrompt", null), "");
            cfg.inputKeepOriginal = sp.getBoolean("inputKeepOriginal", true);
            cfg.incomingTargetLang = nonEmpty(sp.getString("incomingTargetLang", null), "zh");
            cfg.outgoingTargetLang = nonEmpty(sp.getString("outgoingTargetLang", null), "vi");
            cfg.uiLocalize = sp.getBoolean("uiLocalize", true);
        } catch (Throwable t) {
            logSafe(TAG + " load settings config fail: " + t);
        }
        return cfg;
    }

    /**
     * 打开模块自身 prefs：优先 MODE_WORLD_READABLE。LSPosed 新版
     * XSharedPreferences（xposedsharedprefs）要求模块自己用
     * MODE_WORLD_READABLE 打开 prefs，LSPosed 才把文件重定向到它管理的
     * 目录并放行该模式，被 hook 的 App（Zalo）才能读到；MODE_PRIVATE
     * 写出来的文件对 Zalo 的 UID 不可读，Zalo 侧会拿到默认配置（无 API
     * key、不翻译）。Android 13+ 上
     * 该模式可能抛 SecurityException，回落 MODE_PRIVATE。注意：不要加
     * 回 setReadable，那是另一回事。
     */
    static SharedPreferences openPrefs(Context ctx) {
        try {
            return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE);
        } catch (SecurityException e) {
            logSafe(TAG + " MODE_WORLD_READABLE not supported, fallback MODE_PRIVATE: " + e);
            return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        }
    }

    /** 设置界面进程侧保存（不再改文件权限；跨进程可读由 LSPosed 重定向保证）。 */
    public void saveForSettings(Context ctx) {
        try {
            SharedPreferences sp = openPrefs(ctx);
            SharedPreferences.Editor ed = sp.edit();
            ed.putString("baseUrl", baseUrl);
            ed.putString("apiKey", apiKey);
            ed.putString("model", model);
            ed.putString("engine", engine);
            ed.putBoolean("enabled", enabled);
            ed.remove("autoIncoming"); // 旧版双开关已合并，旧键清掉
            ed.putString("customPrompt", customPrompt);
            ed.putBoolean("inputKeepOriginal", inputKeepOriginal);
            ed.putString("incomingTargetLang", incomingTargetLang);
            ed.putString("outgoingTargetLang", outgoingTargetLang);
            ed.putBoolean("uiLocalize", uiLocalize);
            ed.commit();
        } catch (Throwable t) {
            logSafe(TAG + " save config fail: " + t);
        }
    }

    /** 解析 SharedPreferences XML（只读 string/boolean 两类）。 */
    static Map<String, String> readPrefsXml(File f) throws Exception {
        Map<String, String> kv = new HashMap<String, String>();
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            XmlPullParser p = Xml.newPullParser();
            p.setInput(fis, "UTF-8");
            int ev = p.getEventType();
            String curName = null;
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String tag = p.getName();
                    if ("string".equals(tag) || "boolean".equals(tag)) {
                        curName = p.getAttributeValue(null, "name");
                        if ("boolean".equals(tag)) {
                            kv.put(curName, p.getAttributeValue(null, "value"));
                            curName = null;
                        }
                    } else {
                        curName = null;
                    }
                } else if (ev == XmlPullParser.TEXT) {
                    if (curName != null) {
                        kv.put(curName, p.getText());
                        curName = null;
                    }
                }
                ev = p.next();
            }
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return kv;
    }

    static String nonEmpty(String v, String def) {
        return (v == null || v.length() == 0) ? def : v;
    }

    /** 未配 API 地址时翻译功能不可用（界面会提示去设置里填）。密钥可空：免密钥的公开 API（如 bilibili Index-Translate）不需要密钥。 */
    public boolean hasApi() {
        return baseUrl != null && baseUrl.length() > 0
                && model != null && model.length() > 0;
    }
}
