package com.zalocn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * 配置读取广播入口（宿主进程 Zalo 向模块进程要配置）。
 *
 * 【为什么用广播而不是 ContentProvider】
 *   ContentProvider 在 Android 11+ 会被包可见性（package visibility）拦住：
 *   Zalo 进程看不见 com.zalocn，调 content://com.zalocn.zalocncfg 会失败。
 *   而「显式组件的广播」（setClassName 指定目标）不受该限制。
 *   WXFY 的 ConfigReceiver 就是这个思路（母版 = WXFY），已验证可行。
 *
 * 【与 WXFY 的关系】
 *   同一套实现，差异只有：action 常量、信任的宿主包名。
 */
public class ConfigReceiver extends BroadcastReceiver {

    /** 宿主进程请求配置的动作。 */
    public static final String ACTION_GET_CONFIG = "com.zalocn.GET_CONFIG";

    private static final String TAG = "ZALO-ZH";

    /** 允许读取配置的宿主 App 包名。 */
    private static final String HOST_PKG = "com.zing.zalo";

    private Context ctx;

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            this.ctx = context;
            if (intent == null) {
                return;
            }
            if (!ACTION_GET_CONFIG.equals(intent.getAction())) {
                return;
            }
            if (!trusted()) {
                Log.w(TAG, "receiver reject(get): untrusted sender");
                return;
            }
            setResultCode(android.app.Activity.RESULT_OK);
            setResultExtras(configBundle(context));
            Log.i(TAG, "receiver getConfig");
        } catch (Throwable t) {
            Log.e(TAG, " receiver fail: " + t);
        }
    }

    /** 组装要交给宿主进程的配置。 */
    static Bundle configBundle(Context context) {
        Bundle out = new Bundle();
        try {
            TranslateConfig cfg = TranslateConfig.loadForSettings(context);
            if (cfg == null) {
                cfg = new TranslateConfig();
            }
            out.putBoolean("ok", true);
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
            String profiles = ModelProfile.readRawFromPrefs(context);
            out.putString("modelProfiles", profiles);
        } catch (Throwable t) {
            Log.e(TAG, " configBundle fail: " + t);
            out.putBoolean("ok", false);
        }
        return out;
    }

    /** 只放行 Zalo 宿主进程（以及 root / 本进程）。 */
    private boolean trusted() {
        int uid = -1;
        try {
            java.lang.reflect.Method m = BroadcastReceiver.class.getMethod("getSentFromUid");
            Object v = m.invoke(this);
            if (v instanceof Integer) {
                uid = ((Integer) v).intValue();
            }
        } catch (Throwable t) {
            uid = -1;
        }
        if (uid < 0) {
            return true;    // 老系统拿不到发送方，放行（动作只读配置）
        }
        if (uid == 0 || uid == android.os.Process.myUid()) {
            return true;
        }
        try {
            String[] pkgs = this.ctx == null ? null : this.ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                for (int i = 0; i < pkgs.length; i++) {
                    if (HOST_PKG.equals(pkgs[i])) {
                        return true;
                    }
                }
            }
            Log.w(TAG, "receiver uid=" + uid + " pkg not " + HOST_PKG);
        } catch (Throwable t) {
            Log.w(TAG, "receiver uid lookup fail: " + t);
        }
        return false;
    }
}
