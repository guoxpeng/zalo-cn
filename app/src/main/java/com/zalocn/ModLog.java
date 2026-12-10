package com.zalocn;

import android.util.Log;

/**
 * 统一日志出口。
 *
 * 【为什么不能直接用 XposedBridge.log()】
 *   设置页（TranslateSettingsActivity）与 Zalo 进程是两个进程。
 *   设置页进程里没有 Xposed 框架注入，XposedBridge 这个类根本不存在，
 *   一旦静态引用就会抛 NoClassDefFoundError，设置页直接闪退。
 *
 *   历史上为了让设置页不闪退，曾把 de.robv.android.xposed.* 的编译期 stub
 *   一起打进 APK。结果 Vector 判定「模块自带 Xposed API」，直接拒绝加载整个模块：
 *     VectorLegacyBridge: Cannot load module: com.zalocn
 *     VectorLegacyBridge:   The Xposed API classes are compiled into the module's APK.
 *
 *   所以正确做法是反过来的：
 *     · 只在 Zalo 进程跑的类（MainHook/MessageHook/HookUtil）—— 保留 Xposed API 引用，
 *       由框架提供实现；
 *     · 设置页也会跑的类（TranslateConfig/ModelProfile/LlmClient/FreeTranslateClient/
 *       TranslateStore/TransRouter）—— 一律走本类，用 android.util.Log，
 *       彻底不静态引用 Xposed API。
 *
 * 【日志去向】
 *   在 Zalo 进程里 android.util.Log 同样会进 logcat（tag = ZALO-ZH），
 *   排查问题不受影响。
 */
public final class ModLog {

    private ModLog() {
    }

    static void i(String tag, String msg) {
        try {
            Log.i(tag, msg);
        } catch (Throwable ignored) {
        }
    }

    static void w(String tag, String msg) {
        try {
            Log.w(tag, msg);
        } catch (Throwable ignored) {
        }
    }

    static void e(String tag, String msg) {
        try {
            Log.e(tag, msg);
        } catch (Throwable ignored) {
        }
    }

    static void d(String tag, String msg) {
        try {
            Log.d(tag, msg);
        } catch (Throwable ignored) {
        }
    }
}
