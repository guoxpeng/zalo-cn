package com.zalocn;

import android.content.Context;

/**
 * 宿主进程（Zalo）的 Context 持有者。
 *
 * 【为什么需要】
 *   ConfigBridge 要用 ContentResolver 跨进程问模块进程要配置，
 *   这需要宿主进程的 Context。
 *   Xposed 回调里拿 Context 的可靠途径是 XC_LoadPackage.LoadPackageParam.appContext，
 *   它在模块加载宿主包时就有了。
 *
 * 【与 WXFY 的关系】
 *   对应 WXFY 的 com.weixinfy.ConfigStore.hookContext()（母版 = WXFY），
 *   差异只是保存的位置不同：WXFY 存在 ConfigStore 里，这里独立成类，
 *   避免 ConfigStore 依赖宿主包名。
 */
final class HostContext {

    private HostContext() {
    }

    private static volatile Context ctx;

    static void set(Context c) {
        if (c != null) {
            ctx = c;
        }
    }

    static Context get() {
        Context c = ctx;
        if (c != null) {
            return c;
        }
        // 兜底：ActivityThread.currentApplication() 是 Android 内部标准做法，
        // 任何进程都能拿到当前 Application。
        // Vector 的 LoadPackageParam 没有 appContext 字段，attachBaseContext/onCreate
        // hook 也可能注册得太晚（Application 已创建完），所以必须有这条兜底。
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method m = at.getMethod("currentApplication");
            Object app = m.invoke(null);
            if (app instanceof Context) {
                ctx = (Context) app;
                return ctx;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
