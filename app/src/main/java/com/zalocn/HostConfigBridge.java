package com.zalocn;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/**
 * 宿主进程（Zalo）侧的配置读取入口。
 *
 * 【背景】
 *   Vector 的 legacy 桥把 Xposed 框架类放在框架自己的 ClassLoader 里，
 *   模块代码 Class.forName("de.robv.android.xposed.XSharedPreferences") 会抛
 *       ClassNotFoundException: de.robv.android.xposed.XSharedPreferences
 *   所以 Zalo 进程没法用 XSharedPreferences 读模块 prefs，
 *   也读不了 /data/misc/<uuid>/prefs/（/data/misc 是 700 root）。
 *
 *   结果：Zalo 进程只能拿到默认配置 —— baseUrl=openai.com、apiKey 空，
 *   翻译请求会打到错误的地址，用户在设置页填的配置完全没生效。
 *
 * 【解法】
 *   模块进程（com.zalocn）持有真实 prefs，通过 ConfigBridge 这个 ContentProvider
 *   把配置交给宿主进程。这里就是宿主侧的调用方。
 *
 * 【与 WXFY 的关系】
 *   与 WXFY 的 com.weixinfy.ConfigStore.readBridge() 是同一套实现（母版 = WXFY），
 *   差异只有 authority 和被信任的宿主包名。
 */
final class HostConfigBridge {

    private HostConfigBridge() {
    }

    /** 正在刷新（防止并发重复触发跨进程调用）。 */
    private static volatile boolean refreshing = false;
    /** 广播失败不再刷日志。 */
    private static volatile boolean bridgeFailLogged = false;
    /** ContentProvider 只试一次（包可见性拦掉时反复调只会刷系统错误日志）。 */
    private static volatile boolean providerTried = false;

    /** 最近一次从桥接读到的配置（跨进程调用有开销，缓存一下）。 */
    private static volatile Map<String, String> cached = null;
    private static volatile long cachedAt = 0L;

    /**
     * 缓存有效期：3 秒。
     * 太短会让每次读配置都触发跨进程调用（UI 卡顿的来源之一）；
     * 太长会让用户在设置页改完配置后迟迟不生效。
     * 3 秒 + 后台异步刷新 = 既不卡也不迟。
     */
    private static final long CACHE_MS = 3000L;

    /**
     * 向模块进程要配置。失败返回 null（调用方自己决定兜底）。
     *
     * 【为什么用有序广播而不是 ContentProvider】
     *   ContentProvider 在 Android 11+ 会被包可见性拦住：
     *   Zalo 进程看不见 com.zalocn，call("content://com.zalocn.zalocncfg") 直接失败。
     *   显式组件的广播（setClassName）不受该限制。
     *   所以顺序是：广播（主）→ ContentProvider（备，部分 ROM 上可用）。
     */
    /**
     * 读配置。**绝不能在 UI 线程同步阻塞**。
     *
     * 【卡死事故复盘 —— 必须记住】
     *   早期版本这里直接 sendOrderedBroadcast + lock.wait(900)，
     *   而 MessageHook.onBeforeSetMessage（UI 线程的 setText hook）每次渲染消息
     *   都会调 loadForHookFresh() -> loadForHook() -> 本方法。
     *   结果：每渲染一条消息就阻塞 UI 线程最多 900ms，Zalo 界面直接卡死。
     *
     * 【现在的规则】
     *   · UI 线程：只读缓存，绝不触发跨进程调用；
     *   · 跨进程调用只在后台线程做，结果写回缓存；
     *   · 缓存有有效期，过期后在后台线程异步刷新，不阻塞调用方。
     */
    static Map<String, String> read() {
        long now = System.currentTimeMillis();
        Map<String, String> c = cached;
        if (c != null) {
            if (now - cachedAt < CACHE_MS) {
                return c;                       // 缓存新鲜，直接返回
            }
            scheduleRefresh();                  // 过期了：后台异步刷新，本次仍返回旧值
            return c;
        }
        // 还没有任何配置：只有后台线程才允许去同步取一次
        if (!isMainThread() && !refreshing) {
            refreshing = true;
            try {
                Map<String, String> m = fetchBlocking();
                if (m != null && !m.isEmpty()) {
                    cached = m;
                    cachedAt = System.currentTimeMillis();
                    return m;
                }
            } finally {
                refreshing = false;
            }
        } else {
            // UI 线程上第一次调用：不阻塞，返回 null（调用方用默认值兜底）
            scheduleRefresh();
        }
        return null;
    }

    /** 是否在主线程。 */
    private static boolean isMainThread() {
        try {
            return android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
        } catch (Throwable t) {
            return true;    // 判断不了就按主线程处理（保守，不阻塞）
        }
    }

    /** 后台线程刷新配置（不阻塞调用方）。 */
    private static void scheduleRefresh() {
        if (refreshing) {
            return;
        }
        refreshing = true;
        try {
            new Thread(new Runnable() {
                public void run() {
                    try {
                        Map<String, String> m = fetchBlocking();
                        if (m != null && !m.isEmpty()) {
                            cached = m;
                            cachedAt = System.currentTimeMillis();
                            Log.i("ZALO-ZH", "config refreshed in background, keys=" + m.size());
                        }
                    } catch (Throwable t) {
                        Log.w("ZALO-ZH", "background refresh fail: " + t);
                    } finally {
                        refreshing = false;
                    }
                }
            }).start();
        } catch (Throwable t) {
            refreshing = false;
        }
    }

    /** 真正去取配置（会阻塞，只允许在后台线程调用）。 */
    private static Map<String, String> fetchBlocking() {
        // 硬保护：绝不在主线程做同步跨进程调用。
        // sendOrderedBroadcast 的 resultReceiver 回调是在调用方主线程执行的，
        // 后面的 lock.wait() 会直接卡住 UI —— 这就是之前 Zalo 卡死的根因。
        if (isMainThread()) {
            Log.w("ZALO-ZH", "fetchBlocking refused on main thread");
            return null;
        }
        Context ctx = HostContext.get();
        if (ctx == null) {
            return null;
        }
        // ① 有序广播（不受包可见性限制）
        Map<String, String> viaBc = readByBroadcast(ctx);
        if (viaBc != null && !viaBc.isEmpty()) {
            return viaBc;
        }
        // ② ContentProvider 兜底
        return readByProvider(ctx);
    }

    /** 有序广播问配置。 */
    /**
     * 通过 ContentProvider 向模块进程取某条消息的存档原文。
     * 同步调用，失败返回 null。
     */
    static String readOriginal(final Context ctx, final String key) {
        try {
            if (ctx == null || key == null || key.length() == 0) {
                return null;
            }
            Bundle out = ctx.getContentResolver().call(
                    Uri.parse("content://" + ConfigBridge.AUTHORITY), "getOriginal", key, null);
            if (out == null) {
                return null;
            }
            if (!out.getBoolean("ok", false)) {
                return null;
            }
            String v = out.getString("content");
            return (v == null || v.length() == 0) ? null : v;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Map<String, String> readByBroadcast(final Context ctx) {
        final Object lock = new Object();
        final Bundle[] holder = new Bundle[1];
        try {
            android.content.Intent i = new android.content.Intent(ConfigReceiver.ACTION_GET_CONFIG);
            i.setClassName("com.zalocn", "com.zalocn.ConfigReceiver");
            ctx.sendOrderedBroadcast(i, null, new android.content.BroadcastReceiver() {
                public void onReceive(android.content.Context c, android.content.Intent intent) {
                    Bundle r = null;
                    try {
                        r = getResultExtras(false);
                    } catch (Throwable t) {
                        Log.w("ZALO-ZH", "result extras fail: " + t);
                    }
                    synchronized (lock) {
                        holder[0] = r;
                        lock.notifyAll();
                    }
                }
            }, null, android.app.Activity.RESULT_OK, null, null);
            synchronized (lock) {
                if (holder[0] == null) {
                    lock.wait(700L);
                }
                Bundle r = holder[0];
                Log.i("ZALO-ZH", "broadcast result bundle=" + (r == null ? "null" : ("keys=" + r.keySet().size() + " ok=" + r.getBoolean("ok", false))));
                if (r == null || !r.getBoolean("ok", false)) {
                    return null;
                }
                Map<String, String> m = new HashMap<String, String>();
                String[] keys = {"baseUrl", "apiKey", "model", "engine", "enabled",
                        "customPrompt", "inputKeepOriginal", "incomingTargetLang",
                        "outgoingTargetLang", "uiLocalize", "recallOriginal"};
                for (int k = 0; k < keys.length; k++) {
                    String v = r.getString(keys[k]);
                    if (v != null) {
                        m.put(keys[k], v);
                    }
                }
                String profiles = r.getString("modelProfiles");
                if (profiles != null && profiles.length() > 0) {
                    m.put("modelProfiles", profiles);
                }
                Log.i("ZALO-ZH", "config from broadcast, keys=" + m.size());
                return m;
            }
        } catch (Throwable t) {
            if (!bridgeFailLogged) {
                bridgeFailLogged = true;
                Log.w("ZALO-ZH", "broadcast bridge fail: " + t);
            }
            return null;
        }
    }

    /** ContentProvider 兜底。 */
    private static Map<String, String> readByProvider(Context ctx) {
        if (providerTried) {
            return null;
        }
        providerTried = true;
        try {
            Bundle out = ctx.getContentResolver().call(
                    Uri.parse("content://" + ConfigBridge.AUTHORITY), "getConfig", null, null);
            if (out == null || !out.getBoolean("ok", false)) {
                return null;
            }
            Map<String, String> m = new HashMap<String, String>();
            String[] keys = {"baseUrl", "apiKey", "model", "engine", "enabled",
                    "customPrompt", "inputKeepOriginal", "incomingTargetLang",
                    "outgoingTargetLang", "uiLocalize"};
            for (int i = 0; i < keys.length; i++) {
                String v = out.getString(keys[i]);
                if (v != null) {
                    m.put(keys[i], v);
                }
            }
            String profiles = out.getString("modelProfiles");
            if (profiles != null && profiles.length() > 0) {
                m.put("modelProfiles", profiles);
            }
            Log.i("ZALO-ZH", "config from provider, keys=" + m.size());
            return m;
        } catch (Throwable t) {
            Log.w("ZALO-ZH", "provider unavailable (package visibility): " + t);
            return null;
        }
    }

    /** 丢掉缓存，强制下次重新走桥接（用户刚改完设置时调用）。 */
    static void invalidate() {
        cached = null;
        cachedAt = 0L;
    }
}
