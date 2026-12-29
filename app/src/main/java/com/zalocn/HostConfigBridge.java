package com.zalocn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.util.Log;
import com.translationandroid.ipc.SecureConfigIpc;
import java.util.HashMap;
import java.util.Map;

/* JADX INFO: loaded from: classes2.dex */
final class HostConfigBridge {
    private static final long CACHE_MS = 30000;
    private static volatile boolean refreshing = false;
    private static volatile boolean bridgeFailLogged = false;
    private static volatile boolean providerTried = false;
    private static volatile Map<String, String> cached = null;
    private static volatile long cachedAt = 0;

    private HostConfigBridge() {
    }

    static Map<String, String> read() {
        long jCurrentTimeMillis = System.currentTimeMillis();
        Map<String, String> map = cached;
        if (map != null) {
            if (jCurrentTimeMillis - cachedAt < CACHE_MS) {
                return map;
            }
            scheduleRefresh();
            return map;
        }
        if (!isMainThread() && !refreshing) {
            refreshing = true;
            try {
                Map<String, String> mapFetchBlocking = fetchBlocking();
                if (mapFetchBlocking != null && !mapFetchBlocking.isEmpty()) {
                    cached = mapFetchBlocking;
                    cachedAt = System.currentTimeMillis();
                    return mapFetchBlocking;
                }
                return null;
            } finally {
                refreshing = false;
            }
        }
        scheduleRefresh();
        return null;
    }

    private static boolean isMainThread() {
        try {
            return Looper.myLooper() == Looper.getMainLooper();
        } catch (Throwable th) {
            return true;
        }
    }

    private static void scheduleRefresh() {
        if (refreshing) {
            return;
        }
        refreshing = true;
        try {
            new Thread(new Runnable() { // from class: com.zalocn.HostConfigBridge.1
                @Override // java.lang.Runnable
                public void run() {
                    try {
                        Map mapFetchBlocking = HostConfigBridge.fetchBlocking();
                        if (mapFetchBlocking != null && !mapFetchBlocking.isEmpty()) {
                            Map unused = HostConfigBridge.cached = mapFetchBlocking;
                            long unused2 = HostConfigBridge.cachedAt = System.currentTimeMillis();
                            Log.i("ZALO-ZH", "config refreshed in background, keys=" + mapFetchBlocking.size());
                        }
                    } catch (Throwable th) {
                        Log.w("ZALO-ZH", "background refresh fail: " + th);
                    } finally {
                        // Startup may run before HostContext exists. Even a null/successful
                        // fetch must release this flag so a later scan can read real settings.
                        HostConfigBridge.refreshing = false;
                    }
                }
            }).start();
        } catch (Throwable th) {
            refreshing = false;
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static Map<String, String> fetchBlocking() {
        if (isMainThread()) {
            Log.w("ZALO-ZH", "fetchBlocking refused on main thread");
            return null;
        }
        Context context = HostContext.get();
        if (context == null) {
            return null;
        }
        Map<String, String> byBroadcast = readByBroadcast(context);
        if (byBroadcast != null && !byBroadcast.isEmpty()) {
            return byBroadcast;
        }
        return readByProvider(context);
    }

    static String readOriginal(Context context, String str) {
        Bundle bundleCall;
        String string;
        if (context != null && str != null) {
            try {
                if (str.length() == 0 || (bundleCall = context.getContentResolver().call(Uri.parse("content://com.zalocn.zalocncfg"), "getOriginal", str, (Bundle) null)) == null || !bundleCall.getBoolean("ok", false) || (string = bundleCall.getString("content")) == null || string.length() == 0) {
                    return null;
                }
                return string;
            } catch (Throwable th) {
                return null;
            }
        }
        return null;
    }

    private static Map<String, String> readByBroadcast(Context context) {
        final Object obj = new Object();
        final Bundle[] bundleArr = new Bundle[1];
        try {
            Intent intent = new Intent(ConfigReceiver.ACTION_GET_CONFIG);
            intent.setClassName("com.zalocn", "com.zalocn.ConfigReceiver");
            SecureConfigIpc.sendOrderedBroadcastWithIdentity(context, intent, null, new BroadcastReceiver() { // from class: com.zalocn.HostConfigBridge.2
                @Override // android.content.BroadcastReceiver
                public void onReceive(Context context2, Intent intent2) {
                    Bundle resultExtras;
                    try {
                        resultExtras = getResultExtras(false);
                    } catch (Throwable th) {
                        Log.w("ZALO-ZH", "result extras fail: " + th);
                        resultExtras = null;
                    }
                    synchronized (obj) {
                        bundleArr[0] = resultExtras;
                        obj.notifyAll();
                    }
                }
            }, null, -1, null, null);
            synchronized (obj) {
                if (bundleArr[0] == null) {
                    obj.wait(700L);
                }
                Bundle bundle = bundleArr[0];
                Log.i("ZALO-ZH", "broadcast result bundle=" + (bundle == null ? "null" : "keys=" + bundle.keySet().size() + " ok=" + bundle.getBoolean("ok", false)));
                if (bundle != null && bundle.getBoolean("ok", false)) {
                    HashMap map = new HashMap();
                    String[] strArr = {"baseUrl", "apiKey", "model", "engine", "enabled", "customPrompt", "inputKeepOriginal", "incomingTargetLang", "outgoingTargetLang", "uiLocalize", "recallOriginal"};
                    for (int i = 0; i < 11; i++) {
                        String string = bundle.getString(strArr[i]);
                        if (string != null) {
                            map.put(strArr[i], string);
                        }
                    }
                    String string2 = bundle.getString("modelProfiles");
                    if (string2 != null && string2.length() > 0) {
                        map.put("modelProfiles", string2);
                    }
                    Log.i("ZALO-ZH", "config from broadcast, keys=" + map.size());
                    return map;
                }
                return null;
            }
        } catch (Throwable th) {
            if (!bridgeFailLogged) {
                bridgeFailLogged = true;
                Log.w("ZALO-ZH", "broadcast bridge fail: " + th);
            }
            return null;
        }
    }

    private static Map<String, String> readByProvider(Context context) {
        if (providerTried) {
            return null;
        }
        providerTried = true;
        try {
            Bundle bundleCall = context.getContentResolver().call(Uri.parse("content://com.zalocn.zalocncfg"), "getConfig", (String) null, (Bundle) null);
            if (bundleCall != null) {
                if (bundleCall.getBoolean("ok", false)) {
                    HashMap map = new HashMap();
                    String[] strArr = {"baseUrl", "apiKey", "model", "engine", "enabled", "customPrompt", "inputKeepOriginal", "incomingTargetLang", "outgoingTargetLang", "uiLocalize"};
                    for (int i = 0; i < 10; i++) {
                        String string = bundleCall.getString(strArr[i]);
                        if (string != null) {
                            map.put(strArr[i], string);
                        }
                    }
                    String string2 = bundleCall.getString("modelProfiles");
                    if (string2 != null && string2.length() > 0) {
                        map.put("modelProfiles", string2);
                    }
                    Log.i("ZALO-ZH", "config from provider, keys=" + map.size());
                    return map;
                }
            }
            return null;
        } catch (Throwable th) {
            Log.w("ZALO-ZH", "provider unavailable (package visibility): " + th);
            return null;
        }
    }

    static void invalidate() {
        cached = null;
        cachedAt = 0L;
    }
}
