package com.zalocn;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

/**
 * 配置桥接 Provider：给宿主进程（Zalo）读模块配置用。
 *
 * 【为什么必须有它】
 *   Vector 的 legacy 桥把 Xposed 框架类放在框架自己的 ClassLoader 里，
 *   模块代码用 Class.forName("de.robv.android.xposed.XSharedPreferences") 会得到
 *       java.lang.ClassNotFoundException: de.robv.android.xposed.XSharedPreferences
 *   （XposedInit.getLoadedModules() 这些框架内部 API 只有框架自己能调）
 *
 *   于是 Zalo 进程读不到模块 prefs：
 *     · /data/misc/<uuid>/prefs/<pkg>/  → /data/misc 是 700 root，宿主进程进不去
 *     · /data/data/<pkg>/shared_prefs/  → 用了 MODE_WORLD_READABLE 时根本不存在
 *   结果：Zalo 进程只能拿到默认配置（baseUrl=openai.com、apiKey 空），
 *   翻译请求会打到错误的地址。
 *
 *   解决办法就是本 Provider：模块进程（com.zalocn）持有真实 prefs，
 *   宿主进程通过 ContentResolver.call() 来取。
 *
 * 【安全】
 *   用 Binder.getCallingUid() 校验调用方包名，只放行 Zalo 宿主进程，
 *   不对其它应用暴露读密钥的能力。
 *
 * 【与 WXFY 的关系】
 *   本类与 WXFY 的 com.weixinfy.ConfigBridge 是同一套实现（母版 = WXFY），
 *   差异只有：包名、authority、被信任的宿主包名。
 */
public class ConfigBridge extends ContentProvider {

    private static final String TAG = "ZALO-ZH";

    /** 与 manifest 里 android:authorities 一致，改一处必须改两处。 */
    public static final String AUTHORITY = "com.zalocn.zalocncfg";

    /** 允许读取配置的宿主 App 包名。 */
    private static final String HOST_PKG = "com.zing.zalo";

    /** 宿主进程用来定位模块 prefs 的绝对路径（模块进程自己写，绝对路径共享）。 */
    private static final String PREFS_FILE = "/data/misc/%s/prefs/com.zalocn/zalocn_translate.xml";

    @Override
    public boolean onCreate() {
        return true;
    }

    /** 只放行 Zalo 宿主进程（以及本进程 / root）。 */
    private boolean trustedCaller() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || uid == 0 || uid == 1000) {
            return true;
        }
        try {
            String[] pkgs = getContext().getPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                for (int i = 0; i < pkgs.length; i++) {
                    if (HOST_PKG.equals(pkgs[i])) {
                        return true;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "bridge uid lookup fail: " + t);
        }
        Log.w(TAG, "bridge reject uid=" + uid);
        return false;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        out.putBoolean("ok", false);
        if (!trustedCaller()) {
            return out;
        }
        boolean ok = false;
        try {
            Context c = getContext();
            if ("getConfig".equals(method)) {
                TranslateConfig cfg = TranslateConfig.loadForSettings(c);
                if (cfg == null) {
                    cfg = new TranslateConfig();
                }
                out.putString("baseUrl", cfg.baseUrl);
                out.putString("apiKey", cfg.apiKey);
                out.putString("model", cfg.model);
                out.putString("engine", cfg.engine);
                out.putString("enabled", cfg.enabled ? "true" : "false");
                out.putString("customPrompt", cfg.customPrompt);
                out.putString("inputKeepOriginal", cfg.inputKeepOriginal ? "true" : "false");
                out.putString("incomingTargetLang", cfg.incomingTargetLang);
                out.putString("outgoingTargetLang", cfg.outgoingTargetLang);
                out.putString("uiLocalize", cfg.uiLocalize ? "true" : "false");
                // 撤回信息抓取开关（撤回气泡里显示原文 + 淡黄着色）
                out.putString("recallOriginal",
                        MessageArchive.isEnabled(c) ? "true" : "false");
                // 模型模板原始 JSON：DeepSeek failover 靠它拿到带 key 的模板
                String profiles = null;
                try {
                    profiles = ModelProfile.readRawFromPrefs(c);
                } catch (Throwable ignored) {
                }
                out.putString("modelProfiles", profiles);
                ok = true;
            } else if ("getProfiles".equals(method)) {
                String profiles = ModelProfile.readRawFromPrefs(c);
                out.putString("modelProfiles", profiles);
                ok = profiles != null;
            } else if ("getOriginal".equals(method)) {
                // 按消息唯一 id 取存档里的原文（撤回后 Zalo 把原文清了，
                // 只有存档里还留着）。
                // 走 ContentProvider 而不是广播：广播可能被后台冻结/限流丢掉，
                // 而配置同步一直走的是 provider，说明这条路可靠。
                String key = arg;
                if (key != null && key.length() > 0) {
                    String content = MessageArchive.readByKey(c, key);
                    if (content != null && content.length() > 0) {
                        out.putString("content", content);
                        ok = true;
                    }
                }
            } else if ("ping".equals(method)) {
                ok = true;
            }
        } catch (Throwable t) {
            Log.e(TAG, "bridge call fail: " + t);
        }
        out.putBoolean("ok", ok);
        return out;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
