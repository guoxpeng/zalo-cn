package com.zalocn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.util.Log;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.zalocn.controller.ChatRowBindingToken;
import com.zalocn.controller.IncomingTranslationController;
import com.zalocn.controller.OutgoingTranslationController;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/* JADX INFO: loaded from: classes2.dex */
public class MessageHook {
    private static final int CONTEXT_SIZE = 5;
    private static final int MAX_IN_FLIGHT = 16;
    static final int MENU_RETRANSLATE = 2114977795;
    static final int MENU_SHOW_ORIGINAL = 2114977793;
    static final int MENU_SHOW_TRANSLATED = 2114977794;
    private static final long PERIODIC_SCAN_MS = 600;
    private static final java.util.concurrent.atomic.AtomicBoolean idleScanPending = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final long SCROLL_IDLE_TIMEOUT_MS = 1200;
    static final String TAG = "[ZALO-ZH]";
    private static volatile Class<?> clsChatInputBar;
    private static volatile Class<?> clsChatRow;
    private static volatile Class<?> clsChatRowText;
    private static volatile Class<?> clsChatView;
    private static volatile Class<?> clsMenuView;
    private static volatile Class<?> clsO7g;
    private static volatile Class<?> clsOnScrollListener;
    private static volatile Class<?> clsP7g;
    private static volatile Class<?> clsU56;
    private static volatile Class<?> clsUndoForProbe;
    private static volatile Class<?> clsVv3;
    private static volatile Constructor<?> ctorO7g;
    private static volatile Constructor<?> ctorP7g;
    private static volatile Method mU56b;
    private static volatile Handler mainHandler;
    private static volatile Object menuFactoryInstance;
    private static volatile String selfUid;
    private static volatile TranslateStore store;
    private static volatile ClassLoader zaloCl;
    private static volatile boolean pendingRestoreReceiver = false;
    private static volatile boolean restoreReceiverInstalled = false;
    private static volatile boolean autoTextRowSeen = false;
    private static final AtomicLong autoDiagnostics = new AtomicLong();
    private static volatile long lastAutoScanDiagnostic;
    private static final Set<Integer> diagnosedAutoRows = new HashSet<>();
    private static volatile int iconTranslate = 0;
    private static volatile int colorB60 = 0;
    private static final Set<String> inFlight = Collections.synchronizedSet(new HashSet());
    private static final Map<Object, Boolean> injectedFallback = Collections.synchronizedMap(new WeakHashMap());
    private static final Map<Object, String> origByVv3 = Collections.synchronizedMap(new WeakHashMap());
    private static final Map<String, String> origTexts = Collections.synchronizedMap(new HashMap());
    private static final Map<Object, Boolean> forceRefresh = Collections.synchronizedMap(new WeakHashMap());
    private static final Map<String, Integer> failRetries = Collections.synchronizedMap(new HashMap());
    private static final ExecutorService TRANSLATE_POOL = Executors.newFixedThreadPool(6);
    private static final ExecutorService MANUAL_POOL = Executors.newFixedThreadPool(2);
    private static final ExecutorService ARCHIVE_POOL = createArchivePool();

    private static ExecutorService createArchivePool() {
        java.util.concurrent.ThreadPoolExecutor pool = new java.util.concurrent.ThreadPoolExecutor(
                0, 1, 30L, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<Runnable>(256),
                new java.util.concurrent.ThreadFactory() {
                    @Override public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "zalocn-host-archive");
                        t.setDaemon(true);
                        return t;
                    }
                },
                new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
        return pool;
    }
    private static final Map<Object, Boolean> translateBtnDone = Collections.synchronizedMap(new WeakHashMap());
    private static final Set<Integer> translatingInputs = Collections.synchronizedSet(new HashSet());
    private static final Map<View, RowInfo> rowByView = Collections.synchronizedMap(new WeakHashMap());
    private static volatile boolean listScrolling = false;
    private static final AtomicLong scrollGeneration = new AtomicLong(0);
    private static final Map<Object, Boolean> scrollListenersDone = Collections.synchronizedMap(new WeakHashMap());
    private static volatile boolean scrollListenerTried = false;
    private static volatile Runnable pendingIdleRun = null;
    private static volatile long lastScrollMoveAt = 0;
    private static volatile Runnable periodicScanRun = null;
    private static volatile WeakReference<Object> lastRvRef = null;
    private static volatile WeakReference<View> lastTextRowRef = null;
    private static final Map<Object, Boolean> menusDone = Collections.synchronizedMap(new WeakHashMap());
    private static final Map<String, LinkedHashMap<String, CtxEntry>> recentByThread = Collections.synchronizedMap(new HashMap());
    private static final AtomicLong ctxSeq = new AtomicLong(0);
    private static final Map<Object, String> threadByChatView = Collections.synchronizedMap(new WeakHashMap());
    private static volatile long lastTapMs = 0;
    private static volatile View lastTapView = null;
    private static final Map<String, String> THREAD_NAME_CACHE = new HashMap();

    public static void install(XC_LoadPackage.LoadPackageParam loadPackageParam) {
        zaloCl = loadPackageParam.classLoader;
        try {
            RecallOriginal.installDbAntiRecall();
        } catch (Throwable thDb) {
            XposedBridge.log("[ZALO-ZH] installDbAntiRecall fail: " + thDb);
        }
        try {
            installRowHook(loadPackageParam);
            installRowClickHook();
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] installRowHook fail: " + th);
        }
        try {
            installMenuHook(loadPackageParam);
        } catch (Throwable th2) {
            XposedBridge.log("[ZALO-ZH] installMenuHook fail: " + th2);
        }
        try {
            installTranslateButton(loadPackageParam);
        } catch (Throwable th3) {
            XposedBridge.log("[ZALO-ZH] installTranslateButton fail: " + th3);
        }
        // Event-driven: no continuous background polling loop.
        // Idle scans are triggered by row bind, scroll stop, and translation completion.
    }

    private static void installRowHook(XC_LoadPackage.LoadPackageParam loadPackageParam) throws Throwable {
        Class<?> cls;
        ClassLoader classLoader = loadPackageParam.classLoader;
        clsVv3 = firstClass(classLoader, "ry3", "vv3");
        try {
            cls = Class.forName("com.zing.zalo.data.entity.chat.message.MessageId", false, classLoader);
        } catch (Throwable th) {
            cls = null;
        }
        if (clsVv3 == null) {
            XposedBridge.log("[ZALO-ZH] message class (ry3/vv3) not found");
        }
        try {
            clsChatRow = Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRow", false, classLoader);
            clsChatRowText = Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRowText", false, classLoader);
            clsUndoForProbe = Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRowUndo", false, classLoader);
        } catch (Throwable th2) {
            XposedBridge.log("[ZALO-ZH] ChatRow not found: " + th2);
        }
        clsP7g = firstClass(classLoader, "mdg", "p7g");
        if (clsP7g != null) {
            ctorP7g = findTranslationCtor(clsP7g);
        }
        if (ctorP7g == null) {
            XposedBridge.log("[ZALO-ZH] translation slot ctor unavailable, fallback to inline text");
        }
        clsO7g = firstClass(classLoader, "ldg", "o7g");
        if (clsO7g != null) {
            try {
                ctorO7g = clsO7g.getConstructor(String.class, String.class);
            } catch (Throwable th3) {
                ctorO7g = null;
            }
        }
        Class<?> clsDx3 = firstClass(classLoader, "dx3");
        if (clsDx3 != null) {
            RecallOriginal.setDx3Class(clsDx3);
            XposedBridge.log("[ZALO-ZH] RecallOriginal layout ctx class: " + clsDx3.getName());
        } else {
            XposedBridge.log("[ZALO-ZH] RecallOriginal layout ctx class (dx3/w64) not found");
        }
        if (clsVv3 == null || clsChatRow == null) {
            XposedBridge.log("[ZALO-ZH] row hook skipped (missing core classes)");
            return;
        }
        try {
            Object obj = Class.forName("com.zing.zalocore.CoreUtility", false, classLoader).getField("i").get(null);
            if (obj instanceof String) {
                selfUid = (String) obj;
            }
        } catch (Throwable th5) {
            XposedBridge.log("[ZALO-ZH] selfUid unknown, own-message echo heuristic active: " + th5);
        }
        String str = "installed";
        XC_MethodHook rowHook = new XC_MethodHook() {
            protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                try {
                    MessageHook.onBeforeSetMessage(methodHookParam);
                } catch (Throwable th6) {
                    XposedBridge.log("[ZALO-ZH] onBeforeSetMessage error: " + th6);
                }
            }
        };
        XposedBridge.log("[ZALO-ZH] ChatRow.setMessage hook " + (HookUtil.hookDeep(clsChatRow, "setMessage", new Class[]{clsVv3}, rowHook) ? "installed" : "NOT installed"));
        // A host update may override setMessage without calling the base implementation.
        // Preserve the base archive hook and also observe the concrete text-row override.
        try {
            Method textBinding = clsChatRowText.getMethod("setMessage", clsVv3);
            if (textBinding.getDeclaringClass() != clsChatRow) {
                XposedBridge.hookMethod(textBinding, rowHook);
                XposedBridge.log("[ZALO-ZH] text row override hook installed: " + textBinding.getDeclaringClass().getName());
            }
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable error) {
            XposedBridge.log("[ZALO-ZH] optional text-row override hook unavailable: " + error.getClass().getSimpleName());
        }
        try {
            HookUtil.hookDeep(clsVv3, "I4", new Class[0], new XC_MethodHook() { // from class: com.zalocn.MessageHook.2
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        if (!Boolean.TRUE.equals(methodHookParam.getResult()) && RecallOriginal.hasOriginal(methodHookParam.thisObject)) {
                            Log.i(MessageHook.TAG, "I4 could be forced true: hasOriginal");
                        }
                    } catch (Throwable th6) {
                    }
                }
            });
            XposedBridge.log("[ZALO-ZH] ry3.I4 hook installed");
        } catch (Throwable th6) {
            XposedBridge.log("[ZALO-ZH] ry3.I4 hook fail: " + th6);
        }
        installRestoreReceiver(null);
        try {
            Class<?> cls2 = Class.forName("org.json.JSONObject", false, classLoader);
            int ctorHooked = 0;
            for (Constructor<?> ctor : clsVv3.getDeclaredConstructors()) {
                Class<?>[] pt = ctor.getParameterTypes();
                boolean isJsonCtor = (pt.length == 5 && pt[0] == Integer.TYPE && pt[1] == Integer.TYPE && pt[2] == String.class && pt[3] == cls2 && pt[4] == Boolean.TYPE)
                        || (pt.length == 4 && pt[0] == Integer.TYPE && pt[1] == String.class && pt[2] == cls2 && pt[3] == Boolean.TYPE);
                boolean isMidCtor = (pt.length == 2 && pt[0] == Integer.TYPE && cls != null && pt[1] == cls);
                if (isJsonCtor || isMidCtor) {
                    try {
                        final String label = isMidCtor ? "init-mid" : "init-json";
                        XposedBridge.hookMethod(ctor, new XC_MethodHook() {
                            protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                                try {
                                    RecallOriginal.onMessageArrived(methodHookParam.thisObject, label);
                                } catch (Throwable th7) {
                                }
                            }
                        });
                        ctorHooked++;
                    } catch (Throwable thCtor) {
                        XposedBridge.log("[ZALO-ZH] ctor hook fail: " + thCtor);
                    }
                }
            }
            XposedBridge.log("[ZALO-ZH] message ctor hooks installed: " + ctorHooked + " on " + clsVv3.getName());
            int factoryHooked = 0;
            StringBuilder factoryNames = new StringBuilder();
            for (Method dm : clsVv3.getDeclaredMethods()) {
                if (!Modifier.isStatic(dm.getModifiers()) || dm.getReturnType() != clsVv3) {
                    continue;
                }
                Class<?>[] pt = dm.getParameterTypes();
                boolean isParseFactory = (pt.length == 3 && cls != null && pt[0] == cls && pt[1] == cls2 && pt[2] == Long.TYPE)
                        || (pt.length == 1 && pt[0] == cls2)
                        || (pt.length == 3 && pt[0] == Integer.TYPE && pt[1] == String.class && pt[2] == String.class)
                        || (pt.length == 2 && pt[0] == String.class && pt[1] == String.class)
                        || (pt.length == 3 && pt[2] == String.class && "d0".equals(dm.getName()));
                if (isParseFactory) {
                    try {
                        final String fn = dm.getName();
                        XposedBridge.hookMethod(dm, new XC_MethodHook() {
                            protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                                try {
                                    RecallOriginal.onMessageArrived(methodHookParam.getResult(), fn);
                                } catch (Throwable th7) {
                                }
                            }
                        });
                        factoryHooked++;
                        if (factoryNames.length() > 0) factoryNames.append(',');
                        factoryNames.append(fn);
                    } catch (Throwable thFac) {
                        XposedBridge.log("[ZALO-ZH] factory hook fail " + dm.getName() + ": " + thFac);
                    }
                }
            }
            XposedBridge.log("[ZALO-ZH] message parse hooks installed: " + factoryHooked + " (" + factoryNames + ") on " + clsVv3.getName());
        } catch (Throwable th7) {
            XposedBridge.log("[ZALO-ZH] message parse hook fail: " + th7);
        }
        try {
            HookUtil.hookDeep(clsUndoForProbe, "B2", new Class[]{clsVv3}, new XC_MethodHook() { // from class: com.zalocn.MessageHook.9
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        Object obj2 = methodHookParam.args[0];
                        if (!RecallOriginal.isRecalledPrompt(obj2)) {
                            return;
                        }
                        Object result = methodHookParam.getResult();
                        if ((result instanceof String) && ((String) result).length() != 0) {
                            String strOriginalKeyOf = RecallOriginal.originalKeyOf(obj2);
                            String strFindOriginalOf = RecallOriginal.findOriginalOf(obj2);
                            if (strFindOriginalOf == null) {
                                RecallOriginal.askArchive(methodHookParam.thisObject, obj2, strOriginalKeyOf);
                            } else {
                                methodHookParam.setResult(((String) result) + "\n" + strFindOriginalOf);
                                RecallOriginal.markRecalledRow(methodHookParam.thisObject);
                            }
                        }
                    } catch (Throwable th8) {
                    }
                }
            });
            XposedBridge.log("[ZALO-ZH] ChatRowUndo.B2 hook installed");
            // Startup selfCheck (scans all thread SQLite DBs) disabled by default to save startup I/O and battery.
        } catch (Throwable th9) {
            XposedBridge.log("[ZALO-ZH] ChatRowUndo.B2 hook fail: " + th9);
        }
        try {
            Class<?> cls3 = Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRowHasCaption", false, classLoader);
            Class<?> clsFirstClass = firstClass(classLoader, "dx3");
            if (clsFirstClass == null) {
                XposedBridge.log("[ZALO-ZH] dx3 class not found, skip i2 colorize hook");
            }
            boolean zHookDeep = HookUtil.hookDeep(cls3, "i2", new Class[]{clsVv3, clsFirstClass, Integer.TYPE}, new XC_MethodHook() { // from class: com.zalocn.MessageHook.11
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        RecallOriginal.ensureRecallText(methodHookParam.thisObject);
                    } catch (Throwable th10) {
                        XposedBridge.log("[ZALO-ZH] ensureRecallText error: " + th10);
                    }
                }
            });
            StringBuilder sbAppend = new StringBuilder().append("[ZALO-ZH] ChatRowHasCaption.i2 hook ");
            if (!zHookDeep) {
                str = "NOT installed";
            }
            XposedBridge.log(sbAppend.append(str).toString());
            HookUtil.hookDeep(cls3, "I2", new Class[0], new XC_MethodHook() { // from class: com.zalocn.MessageHook.12
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        RecallOriginal.onRowBound(methodHookParam.thisObject);
                        MessageHook.swapTranslationLayout(methodHookParam.thisObject);
                    } catch (Throwable th10) {
                        XposedBridge.log("[ZALO-ZH] swapTranslationLayout error: " + th10);
                    }
                }
            });
            XposedBridge.log("[ZALO-ZH] ChatRowHasCaption.I2 hook installed");
        } catch (Throwable th10) {
            XposedBridge.log("[ZALO-ZH] ChatRowHasCaption hook fail: " + th10);
        }
    }

    private static void installRestoreReceiver(Context context) {
        try {
            if (restoreReceiverInstalled) {
                return;
            }
            Context applicationContext = HostContext.get();
            if (applicationContext == null) {
                applicationContext = context == null ? null : context.getApplicationContext();
            }
            if (applicationContext == null) {
                pendingRestoreReceiver = true;
                return;
            }
            Context applicationContext2 = applicationContext.getApplicationContext();
            IntentFilter intentFilter = new IntentFilter(ArchiveReceiver.ACTION_RET_RESTORE);
            BroadcastReceiver broadcastReceiver = new BroadcastReceiver() { // from class: com.zalocn.MessageHook.13
                @Override // android.content.BroadcastReceiver
                public void onReceive(Context context2, Intent intent) {
                    try {
                        String stringExtra = intent.getStringExtra("msgId");
                        String stringExtra2 = intent.getStringExtra("content");
                        if (stringExtra != null && stringExtra2 != null && stringExtra2.length() != 0) {
                            RecallOriginal.applyRestored(stringExtra, stringExtra2);
                        }
                    } catch (Throwable th) {
                        Log.w(MessageHook.TAG, "restore recv fail: " + th);
                    }
                }
            };
            if (Build.VERSION.SDK_INT >= 33) {
                applicationContext2.registerReceiver(broadcastReceiver, intentFilter, 2);
            } else {
                applicationContext2.registerReceiver(broadcastReceiver, intentFilter);
            }
            restoreReceiverInstalled = true;
            pendingRestoreReceiver = false;
            XposedBridge.log("[ZALO-ZH] restore receiver registered");
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] restore receiver fail: " + th);
        }
    }

    private static Class<?> firstClass(ClassLoader classLoader, String... strArr) {
        return ZaloCompatibility.firstClass(classLoader, strArr);
    }

    private static Constructor<?> findTranslationCtor(Class<?> cls) {
        for (Constructor<?> constructor : cls.getDeclaredConstructors()) {
            Class<?>[] parameterTypes = constructor.getParameterTypes();
            if (parameterTypes.length == 4 && parameterTypes[0] == String.class && parameterTypes[1] == String.class && parameterTypes[2] == Boolean.TYPE && HashMap.class.isAssignableFrom(parameterTypes[3])) {
                return constructor;
            }
        }
        for (Constructor<?> constructor2 : cls.getDeclaredConstructors()) {
            Class<?>[] parameterTypes2 = constructor2.getParameterTypes();
            if (parameterTypes2.length >= 2 && parameterTypes2[0] == String.class && HashMap.class.isAssignableFrom(parameterTypes2[parameterTypes2.length - 1])) {
                return constructor2;
            }
        }
        return null;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void onBeforeSetMessage(XC_MethodHook.MethodHookParam methodHookParam) throws Exception {
        String str;
        String strMessageKey;
        String cached;
        Object obj = methodHookParam.thisObject;
        Object obj2 = methodHookParam.args[0];
        try {
            if (pendingRestoreReceiver && (obj instanceof View)) {
                installRestoreReceiver(((View) obj).getContext());
            }
        } catch (Throwable th) {
        }
        archiveMessage(obj, obj2);
        try {
            RecallOriginal.onMessage(obj, obj2);
        } catch (Throwable th2) {
        }
        if (!clsChatRowText.isInstance(obj) || obj2 == null) {
            return;
        }
        if (!autoTextRowSeen) {
            autoTextRowSeen = true;
            Log.i("ZALO-ZH", "automatic text-row callback reached");
        }
        lastTextRowRef = new WeakReference<>((View) obj);
        // Keep the current list even when this bind is already translated or config is warming.
        ensureScrollListener((View) obj);
        startPeriodicScan();
        TranslateConfig translateConfigLoadForHookFresh = TranslateConfig.loadForHookFresh();
        if (!translateConfigLoadForHookFresh.enabled) {
            return;
        }
        String str2 = (translateConfigLoadForHookFresh.incomingTargetLang == null || translateConfigLoadForHookFresh.incomingTargetLang.length() <= 0) ? "zh" : translateConfigLoadForHookFresh.incomingTargetLang;
        String diagnosticText = (String) getField(obj2, "f");
        if (autoDiagnostics.get() < 8 && (diagnosticText == null || !containsHan(diagnosticText))) {
            autoDiagnostics.incrementAndGet();
            Log.i("FASTTR-AUTO", "bind enabled=" + translateConfigLoadForHookFresh.enabled
                    + " valid_slot=" + hasValidTranslation(obj2, str2)
                    + " chars=" + (diagnosticText == null ? -1 : diagnosticText.length())
                    + " target=" + str2);
        }
        if (hasValidTranslation(obj2, str2) || (str = (String) getField(obj2, "f")) == null || str.trim().length() < 2) {
            return;
        }
        if ("zh".equals(str2)) {
            if (containsHan(str)) {
                return;
            }
        } else if (str2.equals(detectedLang(obj2))) {
            return;
        }
        Object field = getField(obj2, "b");
        if (field == null || (strMessageKey = messageKey(field)) == null) {
            return;
        }
        String str3 = (String) getField(field, "c");
        if (origTexts.size() > 500) {
            origTexts.clear();
        }
        origTexts.put(strMessageKey, str);
        origByVv3.put(obj2, str);
        recordRecent(str3, strMessageKey, str);
        if (str3 != null) {
            try {
                Object objFindChatViewAncestor = findChatViewAncestor((View) obj);
                if (objFindChatViewAncestor != null) {
                    threadByChatView.put(objFindChatViewAncestor, str3);
                }
            } catch (Throwable th3) {
            }
        }
        TranslateStore translateStoreStoreFor = storeFor(obj);
        if (translateStoreStoreFor != null && translateStoreStoreFor.isHidden(strMessageKey)) {
            return;
        }
        String str4 = (String) getField(obj2, "c");
        View view = (View) obj;
        rowByView.put(view, new RowInfo(strMessageKey, str, str3, str4, obj2, field));
        ensureScrollListener(view);
        if (selfUid != null && selfUid.length() > 0 && selfUid.equals(str4)) {
            return;
        }
        if (translateStoreStoreFor != null && (cached = translateStoreStoreFor.getCached(str, "auto", str2)) != null) {
            injectTranslation(obj2, cached, detectedLang(obj2), str2);
        } else {
            if (!translateConfigLoadForHookFresh.hasApi()) {
                return;
            }
            enqueueTranslation(obj, obj2, field, strMessageKey, str, str3, detectedLang(obj2), -1L, str2, false);
        }
    }

    private static class RowInfo {
        final String key;
        final Object msgId;
        final String sender;
        final String text;
        final String threadId;
        final Object vv3;

        RowInfo(String str, String str2, String str3, String str4, Object obj, Object obj2) {
            this.key = str;
            this.text = str2;
            this.threadId = str3;
            this.sender = str4;
            this.vv3 = obj;
            this.msgId = obj2;
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static boolean enqueueTranslation(Object obj, Object obj2, Object obj3, String str, String str2, String str3, String str4, long j, String str5, boolean z) {
        if ((!z && inFlight.size() >= MAX_IN_FLIGHT) || !inFlight.add(str)) {
            return false;
        }
        // Automatic jobs queued before a scroll must yield to the newly visible rows.
        long requestGeneration = z ? -1L : (j < 0L ? scrollGeneration.get() : j);
        (z ? MANUAL_POOL : TRANSLATE_POOL).execute(new AnonymousClass14(requestGeneration, str, str4, str5, str2, z ? null : recentContext(str3, str2), obj, obj2, obj3, str3));
        return true;
    }

    /* JADX INFO: renamed from: com.zalocn.MessageHook$14, reason: invalid class name */
    static class AnonymousClass14 implements Runnable {
        final /* synthetic */ String val$context;
        final /* synthetic */ String val$detected;
        final /* synthetic */ long val$gen;
        final /* synthetic */ String val$keyRef;
        final /* synthetic */ Object val$msgIdRef;
        final /* synthetic */ Object val$rowRef;
        final /* synthetic */ String val$targetLang;
        final /* synthetic */ String val$textRef;
        final /* synthetic */ String val$threadRef;
        final /* synthetic */ Object val$vv3Ref;

        AnonymousClass14(long j, String str, String str2, String str3, String str4, String str5, Object obj, Object obj2, Object obj3, String str6) {
            this.val$gen = j;
            this.val$keyRef = str;
            this.val$detected = str2;
            this.val$targetLang = str3;
            this.val$textRef = str4;
            this.val$context = str5;
            this.val$rowRef = obj;
            this.val$vv3Ref = obj2;
            this.val$msgIdRef = obj3;
            this.val$threadRef = str6;
        }

        @Override // java.lang.Runnable
        public void run() {
            if (this.val$gen >= 0 && this.val$gen != MessageHook.scrollGeneration.get()) {
                MessageHook.inFlight.remove(this.val$keyRef);
                return;
            }
            TranslateConfig translateConfigLoadForHookFresh = TranslateConfig.loadForHookFresh();
            String str = (this.val$detected == null || this.val$detected.length() <= 0) ? "auto" : this.val$detected;
            if (str.equalsIgnoreCase(this.val$targetLang)) {
                str = "auto";
            }
            final String strTranslate = TransRouter.translate(translateConfigLoadForHookFresh, this.val$textRef, str, this.val$targetLang, this.val$context);
            if (strTranslate != null && MessageHook.store != null) {
                MessageHook.store.putCached(this.val$textRef, "auto", this.val$targetLang, strTranslate);
            }
            MessageHook.mainHandler().post(new Runnable() { // from class: com.zalocn.MessageHook.14.1
                @Override // java.lang.Runnable
                public void run() {
                    int iIntValue;
                    String str2;
                    Handler handlerMainHandler;
                    Runnable runnable;
                    try {
                        MessageHook.applyTranslation(AnonymousClass14.this.val$rowRef, AnonymousClass14.this.val$vv3Ref, AnonymousClass14.this.val$msgIdRef, strTranslate, AnonymousClass14.this.val$targetLang);
                        MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                        if (strTranslate != null) {
                            MessageHook.failRetries.remove(AnonymousClass14.this.val$keyRef);
                        }
                        if (strTranslate == null || MessageHook.store == null) {
                            if (strTranslate == null) {
                                MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                                Integer num = (Integer) MessageHook.failRetries.get(AnonymousClass14.this.val$keyRef);
                                iIntValue = num != null ? num.intValue() : 0;
                                if (MessageHook.failRetries.size() > 200) {
                                    MessageHook.failRetries.clear();
                                }
                                if (iIntValue < 2) {
                                    MessageHook.failRetries.put(AnonymousClass14.this.val$keyRef, Integer.valueOf(iIntValue + 1));
                                    if (MessageHook.store != null) {
                                        MessageHook.store.removeCached(AnonymousClass14.this.val$textRef, "auto", AnonymousClass14.this.val$targetLang);
                                    }
                                    handlerMainHandler = MessageHook.mainHandler();
                                    runnable = new Runnable() { // from class: com.zalocn.MessageHook.14.1.1
                                        @Override // java.lang.Runnable
                                        public void run() {
                                            try {
                                                MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                                                MessageHook.enqueueTranslation(AnonymousClass14.this.val$rowRef, AnonymousClass14.this.val$vv3Ref, AnonymousClass14.this.val$msgIdRef, AnonymousClass14.this.val$keyRef, AnonymousClass14.this.val$textRef, AnonymousClass14.this.val$threadRef, AnonymousClass14.this.val$detected, -1L, AnonymousClass14.this.val$targetLang, false);
                                            } catch (Throwable th) {
                                            }
                                        }
                                    };
                                    handlerMainHandler.postDelayed(runnable, MessageHook.SCROLL_IDLE_TIMEOUT_MS);
                                    return;
                                }
                                MessageHook.failRetries.remove(AnonymousClass14.this.val$keyRef);
                                return;
                            }
                            return;
                        }
                    } catch (Throwable th) {
                        try {
                            XposedBridge.log("[ZALO-ZH] applyTranslation error: " + th);
                            MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                            if (strTranslate != null) {
                                MessageHook.failRetries.remove(AnonymousClass14.this.val$keyRef);
                            }
                            if (strTranslate == null || MessageHook.store == null) {
                                if (strTranslate == null) {
                                    MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                                    Integer num2 = (Integer) MessageHook.failRetries.get(AnonymousClass14.this.val$keyRef);
                                    iIntValue = num2 != null ? num2.intValue() : 0;
                                    if (MessageHook.failRetries.size() > 200) {
                                        MessageHook.failRetries.clear();
                                    }
                                    if (iIntValue < 2) {
                                        MessageHook.failRetries.put(AnonymousClass14.this.val$keyRef, Integer.valueOf(iIntValue + 1));
                                        if (MessageHook.store != null) {
                                            MessageHook.store.removeCached(AnonymousClass14.this.val$textRef, "auto", AnonymousClass14.this.val$targetLang);
                                        }
                                        handlerMainHandler = MessageHook.mainHandler();
                                        runnable = new Runnable() { // from class: com.zalocn.MessageHook.14.1.1
                                            @Override // java.lang.Runnable
                                            public void run() {
                                                try {
                                                    MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                                                    MessageHook.enqueueTranslation(AnonymousClass14.this.val$rowRef, AnonymousClass14.this.val$vv3Ref, AnonymousClass14.this.val$msgIdRef, AnonymousClass14.this.val$keyRef, AnonymousClass14.this.val$textRef, AnonymousClass14.this.val$threadRef, AnonymousClass14.this.val$detected, -1L, AnonymousClass14.this.val$targetLang, false);
                                                } catch (Throwable th2) {
                                                }
                                            }
                                        };
                                        handlerMainHandler.postDelayed(runnable, MessageHook.SCROLL_IDLE_TIMEOUT_MS);
                                        return;
                                    }
                                    MessageHook.failRetries.remove(AnonymousClass14.this.val$keyRef);
                                    return;
                                }
                                return;
                            }
                        } finally {
                            MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                            if (strTranslate != null) {
                                MessageHook.failRetries.remove(AnonymousClass14.this.val$keyRef);
                            }
                            if (strTranslate != null && MessageHook.store != null) {
                                MessageHook.scheduleIdleRescan();
                            } else if (strTranslate == null) {
                                MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                                Integer num3 = (Integer) MessageHook.failRetries.get(AnonymousClass14.this.val$keyRef);
                                iIntValue = num3 != null ? num3.intValue() : 0;
                                if (MessageHook.failRetries.size() > 200) {
                                    MessageHook.failRetries.clear();
                                }
                                if (iIntValue < 2) {
                                    MessageHook.failRetries.put(AnonymousClass14.this.val$keyRef, Integer.valueOf(iIntValue + 1));
                                    if (MessageHook.store != null) {
                                        MessageHook.store.removeCached(AnonymousClass14.this.val$textRef, "auto", AnonymousClass14.this.val$targetLang);
                                    }
                                    MessageHook.mainHandler().postDelayed(new Runnable() { // from class: com.zalocn.MessageHook.14.1.1
                                        @Override // java.lang.Runnable
                                        public void run() {
                                            try {
                                                MessageHook.inFlight.remove(AnonymousClass14.this.val$keyRef);
                                                MessageHook.enqueueTranslation(AnonymousClass14.this.val$rowRef, AnonymousClass14.this.val$vv3Ref, AnonymousClass14.this.val$msgIdRef, AnonymousClass14.this.val$keyRef, AnonymousClass14.this.val$textRef, AnonymousClass14.this.val$threadRef, AnonymousClass14.this.val$detected, -1L, AnonymousClass14.this.val$targetLang, false);
                                            } catch (Throwable th2) {
                                            }
                                        }
                                    }, MessageHook.SCROLL_IDLE_TIMEOUT_MS);
                                } else {
                                    MessageHook.failRetries.remove(AnonymousClass14.this.val$keyRef);
                                }
                            }
                        }
                    }
                    MessageHook.scheduleIdleRescan();
                }
            });
        }
    }

    private static void scheduleIdlePass(final Object obj) {
        try {
            final long jIncrementAndGet = scrollGeneration.incrementAndGet();
            if (pendingIdleRun != null) {
                mainHandler().removeCallbacks(pendingIdleRun);
            }
            Runnable runnable = new Runnable() { // from class: com.zalocn.MessageHook.15
                @Override // java.lang.Runnable
                public void run() {
                    MessageHook.runIdlePass(obj, jIncrementAndGet);
                }
            };
            pendingIdleRun = runnable;
            mainHandler().postDelayed(runnable, 300L);
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] scheduleIdlePass fail: " + th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void scheduleIdleRescan() {
        try {
            if (listScrolling) {
                return;
            }
            final Object obj = lastRvRef == null ? null : lastRvRef.get();
            if (obj == null) {
                return;
            }
            mainHandler().postDelayed(new Runnable() { // from class: com.zalocn.MessageHook.16
                @Override // java.lang.Runnable
                public void run() {
                    try {
                        MessageHook.runIdlePass(obj, -1L);
                    } catch (Throwable th) {
                    }
                }
            }, 200L);
        } catch (Throwable th) {
        }
    }

    private static RowInfo infoFromView(View view) {
        String str;
        Object field;
        String strMessageKey;
        try {
            Object objCallMethod = callMethod(view, "getMessage", new Object[0]);
            if (objCallMethod == null || (str = (String) getField(objCallMethod, "f")) == null || str.trim().length() < 2 || (field = getField(objCallMethod, "b")) == null || (strMessageKey = messageKey(field)) == null) {
                return null;
            }
            String str2 = (String) getField(field, "c");
            String str3 = (String) getField(objCallMethod, "c");
            if (origTexts.size() > 500) {
                origTexts.clear();
            }
            origTexts.put(strMessageKey, str);
            origByVv3.put(objCallMethod, str);
            return new RowInfo(strMessageKey, str, str2, str3, objCallMethod, field);
        } catch (Throwable th) {
            return null;
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    /* JADX WARN: Code duplicated, block: B:51:0x00ab  */
    /* JADX WARN: Code duplicated, block: B:55:0x00bb A[Catch: all -> 0x012b, TryCatch #2 {all -> 0x012b, blocks: (B:26:0x0046, B:29:0x0052, B:31:0x005c, B:33:0x0062, B:35:0x0069, B:37:0x006d, B:40:0x0077, B:43:0x0085, B:45:0x008b, B:52:0x00ad, B:55:0x00bb, B:57:0x00bf, B:59:0x00c7, B:63:0x00d9, B:68:0x00ec, B:70:0x0107, B:48:0x0099, B:65:0x00e3), top: B:91:0x0046, inners: #1 }] */
    /* JADX WARN: Code duplicated, block: B:57:0x00bf A[Catch: all -> 0x012b, TryCatch #2 {all -> 0x012b, blocks: (B:26:0x0046, B:29:0x0052, B:31:0x005c, B:33:0x0062, B:35:0x0069, B:37:0x006d, B:40:0x0077, B:43:0x0085, B:45:0x008b, B:52:0x00ad, B:55:0x00bb, B:57:0x00bf, B:59:0x00c7, B:63:0x00d9, B:68:0x00ec, B:70:0x0107, B:48:0x0099, B:65:0x00e3), top: B:91:0x0046, inners: #1 }] */
    /* JADX WARN: Code duplicated, block: B:62:0x00d7 A[DONT_INVERT] */
    /* JADX WARN: Code duplicated, block: B:63:0x00d9 A[Catch: all -> 0x012b, TRY_LEAVE, TryCatch #2 {all -> 0x012b, blocks: (B:26:0x0046, B:29:0x0052, B:31:0x005c, B:33:0x0062, B:35:0x0069, B:37:0x006d, B:40:0x0077, B:43:0x0085, B:45:0x008b, B:52:0x00ad, B:55:0x00bb, B:57:0x00bf, B:59:0x00c7, B:63:0x00d9, B:68:0x00ec, B:70:0x0107, B:48:0x0099, B:65:0x00e3), top: B:91:0x0046, inners: #1 }] */
    /* JADX WARN: Code duplicated, block: B:70:0x0107 A[Catch: all -> 0x012b, TRY_LEAVE, TryCatch #2 {all -> 0x012b, blocks: (B:26:0x0046, B:29:0x0052, B:31:0x005c, B:33:0x0062, B:35:0x0069, B:37:0x006d, B:40:0x0077, B:43:0x0085, B:45:0x008b, B:52:0x00ad, B:55:0x00bb, B:57:0x00bf, B:59:0x00c7, B:63:0x00d9, B:68:0x00ec, B:70:0x0107, B:48:0x0099, B:65:0x00e3), top: B:91:0x0046, inners: #1 }] */
    public static void runIdlePass(Object obj, long j) {
        int i;
        int i2;
        String cached;
        if (obj != null) {
            try {
                // -1 is the explicit current-view rescan used by the periodic/retry paths.
                if (!(obj instanceof ViewGroup) || (j >= 0L && j != scrollGeneration.get())) {
                    return;
                }
                TranslateConfig translateConfigLoadForHookFresh = TranslateConfig.loadForHookFresh();
                if (!translateConfigLoadForHookFresh.enabled || !translateConfigLoadForHookFresh.hasApi()) {
                    return;
                }
                String str = (translateConfigLoadForHookFresh.incomingTargetLang == null || translateConfigLoadForHookFresh.incomingTargetLang.length() <= 0) ? "zh" : translateConfigLoadForHookFresh.incomingTargetLang;
                TranslateStore translateStoreStoreFor = storeFor(obj);
                ViewGroup viewGroup = (ViewGroup) obj;
                List<View> visibleRows = visibleTextRows(viewGroup);
                int childCount = visibleRows.size();
                long diagnosticNow = android.os.SystemClock.elapsedRealtime();
                if (diagnosticNow - lastAutoScanDiagnostic > 10000L) {
                    lastAutoScanDiagnostic = diagnosticNow;
                    Log.i("FASTTR-AUTO", "scan visible_rows=" + childCount + " pending=" + inFlight.size());
                }
                int i3 = 0;
                while (i3 < childCount) {
                    try {
                        View childAt = visibleRows.get(i3);
                        if (childAt == null) {
                            i = i3;
                            i2 = childCount;
                        } else {
                            RowInfo rowInfoInfoFromView = infoFromView(childAt);
                            if (rowInfoInfoFromView != null) {
                                rowByView.put(childAt, rowInfoInfoFromView);
                            }
                            diagnoseAutoRow(childAt, rowInfoInfoFromView, str, translateStoreStoreFor);
                            if (rowInfoInfoFromView == null || rowInfoInfoFromView.vv3 == null || rowInfoInfoFromView.text == null) {
                                i = i3;
                                i2 = childCount;
                            } else if (hasValidTranslation(rowInfoInfoFromView.vv3, str)) {
                                i = i3;
                                i2 = childCount;
                            } else if ("zh".equals(str) && containsHan(rowInfoInfoFromView.text)) {
                                i = i3;
                                i2 = childCount;
                            } else if (!"zh".equals(str) && str.equals(detectedLang(rowInfoInfoFromView.vv3))) {
                                i = i3;
                                i2 = childCount;
                            } else if (translateStoreStoreFor != null && translateStoreStoreFor.isHidden(rowInfoInfoFromView.key)) {
                                i = i3;
                                i2 = childCount;
                            } else if (selfUid != null && selfUid.length() > 0 && selfUid.equals(rowInfoInfoFromView.sender)) {
                                i = i3;
                                i2 = childCount;
                            } else if (translateStoreStoreFor != null && (cached = translateStoreStoreFor.getCached(rowInfoInfoFromView.text, "auto", str)) != null) {
                                try {
                                    applyTranslation(childAt, rowInfoInfoFromView.vv3, rowInfoInfoFromView.msgId, cached, str);
                                } catch (Throwable th) {
                                    XposedBridge.log("[ZALO-ZH] idle cache apply fail: " + th);
                                }
                                i = i3;
                                i2 = childCount;
                            } else {
                                i = i3;
                                i2 = childCount;
                                enqueueTranslation(childAt, rowInfoInfoFromView.vv3, rowInfoInfoFromView.msgId, rowInfoInfoFromView.key, rowInfoInfoFromView.text, rowInfoInfoFromView.threadId, detectedLang(rowInfoInfoFromView.vv3), j, str, false);
                            }
                        }
                    } catch (Throwable th3) {
                        i = i3;
                        i2 = childCount;
                        XposedBridge.log("[ZALO-ZH] idle row fail: " + th3);
                    }
                    i3 = i + 1;
                    childCount = i2;
                }
            } catch (Throwable th4) {
                XposedBridge.log("[ZALO-ZH] runIdlePass fail: " + th4);
            }
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void onListScrollStateChanged(Object obj, int i) {
        try {
            lastRvRef = new WeakReference<>(obj);
            if (i == 0) {
                listScrolling = false;
                scheduleIdlePass(obj);
            } else {
                listScrolling = true;
                lastScrollMoveAt = System.currentTimeMillis();
                if (pendingIdleRun != null) {
                    mainHandler().removeCallbacks(pendingIdleRun);
                }
            }
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] scroll state fail: " + th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void onListScrolled() {
        listScrolling = true;
        lastScrollMoveAt = System.currentTimeMillis();
        try {
            if (pendingIdleRun != null) {
                mainHandler().removeCallbacks(pendingIdleRun);
            }
        } catch (Throwable th) {
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static boolean isScrollingNow() {
        return listScrolling && lastScrollMoveAt > 0 && System.currentTimeMillis() - lastScrollMoveAt < SCROLL_IDLE_TIMEOUT_MS;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void startPeriodicScan() {
        // One-shot debounced scan (no infinite rescheduling when idle or backgrounded).
        if (!idleScanPending.compareAndSet(false, true)) {
            return;
        }
        try {
            mainHandler().postDelayed(new Runnable() { // from class: com.zalocn.MessageHook.17
                @Override // java.lang.Runnable
                public void run() {
                    idleScanPending.set(false);
                    TranslateConfig translateConfigLoadForHookFresh;
                    try {
                        Object obj = MessageHook.lastRvRef == null ? null : MessageHook.lastRvRef.get();
                        if (obj == null) {
                            View row = lastTextRowRef == null ? null : lastTextRowRef.get();
                            if (row != null && row.isShown()) obj = row.getRootView();
                        }
                        if (obj != null && !MessageHook.isScrollingNow() && (translateConfigLoadForHookFresh = TranslateConfig.loadForHookFresh()) != null && translateConfigLoadForHookFresh.enabled && translateConfigLoadForHookFresh.hasApi()) {
                            MessageHook.runIdlePass(obj, -1L);
                        }
                    } catch (Throwable th) {
                    }
                }
            }, PERIODIC_SCAN_MS);
        } catch (Throwable th) {
            idleScanPending.set(false);
        }
    }

    private static void ensureScrollListener(View view) {
        try {
            if (clsOnScrollListener == null && !scrollListenerTried) {
                scrollListenerTried = true;
                try {
                    clsOnScrollListener = Class.forName("androidx.recyclerview.widget.RecyclerView$OnScrollListener", false, zaloCl);
                } catch (Throwable th) {
                    XposedBridge.log("[ZALO-ZH] OnScrollListener not found, idle-scroll disabled: " + th);
                }
            }
            Object objFindRecyclerViewAncestor = findRecyclerViewAncestor(view);
            if (objFindRecyclerViewAncestor == null) {
                return;
            }
            lastRvRef = new WeakReference<>(objFindRecyclerViewAncestor);
            if (clsOnScrollListener == null || scrollListenersDone.containsKey(objFindRecyclerViewAncestor)) {
                return;
            }
            scrollListenersDone.put(objFindRecyclerViewAncestor, Boolean.TRUE);
            callMethod(objFindRecyclerViewAncestor, "addOnScrollListener", Proxy.newProxyInstance(zaloCl, new Class[]{clsOnScrollListener}, new InvocationHandler() { // from class: com.zalocn.MessageHook.18
                @Override // java.lang.reflect.InvocationHandler
                public Object invoke(Object obj, Method method, Object[] objArr) {
                    try {
                        String name = method.getName();
                        boolean z = true;
                        if ("onScrollStateChanged".equals(name) && objArr != null && objArr.length == 2) {
                            MessageHook.onListScrollStateChanged(objArr[0], ((Integer) objArr[1]).intValue());
                            return null;
                        }
                        if ("onScrolled".equals(name)) {
                            MessageHook.onListScrolled();
                            return null;
                        }
                        if ("hashCode".equals(name)) {
                            return Integer.valueOf(System.identityHashCode(obj));
                        }
                        if ("equals".equals(name)) {
                            if (obj != objArr[0]) {
                                z = false;
                            }
                            return Boolean.valueOf(z);
                        }
                        if ("toString".equals(name)) {
                            return "ZaloZhScrollListener";
                        }
                        return null;
                    } catch (Throwable th2) {
                        XposedBridge.log("[ZALO-ZH] scroll listener fail: " + th2);
                        return null;
                    }
                }
            }));
            XposedBridge.log("[ZALO-ZH] scroll listener attached to chat list");
        } catch (Throwable th2) {
            XposedBridge.log("[ZALO-ZH] ensureScrollListener fail: " + th2);
        }
    }

    /** Bounded visible-row scan also supports hosts that obfuscate RecyclerView class names. */
    private static List<View> visibleTextRows(ViewGroup root) {
        List<View> rows = new ArrayList<>();
        List<View> pending = new ArrayList<>();
        pending.add(root);
        for (int visited = 0; !pending.isEmpty() && visited < 600; visited++) {
            View view = pending.remove(pending.size() - 1);
            if (view == null || !view.isShown()) continue;
            if (clsChatRowText != null && clsChatRowText.isInstance(view)) {
                rows.add(view);
            } else if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = group.getChildCount() - 1; i >= 0 && pending.size() < 600; i--) {
                    pending.add(group.getChildAt(i));
                }
            }
        }
        return rows;
    }

    /** Bounded metadata for skipped rows; no text, IDs, sender values or credentials. */
    private static void diagnoseAutoRow(View row, RowInfo info, String target, TranslateStore translateStore) {
        try {
            Object message = callMethod(row, "getMessage");
            int token = System.identityHashCode(message);
            if (diagnosedAutoRows.size() >= 32 || !diagnosedAutoRows.add(token)) return;
            Object id = getField(message, "b");
            Log.i("FASTTR-AUTO", "row binding=" + (info != null)
                    + " id_a=" + nonEmptyField(id, "a") + " id_b=" + nonEmptyField(id, "b")
                    + " id_c=" + nonEmptyField(id, "c") + " id_d=" + nonEmptyField(id, "d")
                    + " valid=" + hasValidTranslation(message, target)
                    + " han=" + (info != null && containsHan(info.text))
                    + " self=" + (info != null && selfUid != null && selfUid.equals(info.sender))
                    + " hidden=" + (info != null && translateStore != null && translateStore.isHidden(info.key)));
        } catch (Throwable ignored) { }
    }

    private static boolean nonEmptyField(Object object, String name) {
        Object value = getField(object, name);
        return value instanceof String && !((String) value).isEmpty();
    }

    private static Object findRecyclerViewAncestor(View view) {
        for (int i = 0; i < 12 && view != null; i++) {
            try {
                if (isRecyclerView(view)) {
                    return view;
                }
                Object parent = view.getParent();
                view = parent instanceof View ? (View) parent : null;
            } catch (Throwable th) {
            }
        }
        return null;
    }

    private static boolean isRecyclerView(View view) {
        try {
            for (Class<?> superclass = view.getClass(); superclass != null; superclass = superclass.getSuperclass()) {
                if ("androidx.recyclerview.widget.RecyclerView".equals(superclass.getName())) {
                    return true;
                }
            }
            return false;
        } catch (Throwable th) {
            return false;
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void applyTranslation(Object obj, Object obj2, Object obj3, String str, String str2) throws Exception {
        boolean z;
        if (obj == null || str == null) {
            return;
        }
        Object objCallMethod = callMethod(obj, "getMessage", new Object[0]);
        Object objCallMethod2 = objCallMethod == null ? null : callMethod(objCallMethod, "getItemId", new Object[0]);
        ChatRowBindingToken reqToken = new ChatRowBindingToken("", obj3 == null ? "" : String.valueOf(obj3), 0L, str2, 0);
        ChatRowBindingToken curToken = new ChatRowBindingToken("", objCallMethod2 == null ? "" : String.valueOf(objCallMethod2), 0L, str2, 0);
        if (objCallMethod == null || objCallMethod2 == null || obj3 == null || !IncomingTranslationController.canApplyResult(reqToken, curToken, str)) {
            try {
                z = forceRefresh.remove(obj2) != null;
                if (!hasValidTranslation(obj2, str2) || z) {
                    injectTranslation(obj2, str, detectedLang(obj2), str2);
                    return;
                }
                return;
            } catch (Throwable th) {
                return;
            }
        }
        z = forceRefresh.remove(obj2) != null;
        if (hasValidTranslation(obj2, str2) && !z) {
            return;
        }
        injectTranslation(obj2, str, detectedLang(obj2), str2);
        callMethod(obj, "setMessage", obj2);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void swapTranslationLayout(Object obj) throws Exception {
        Boolean bool;
        if (obj == null || (bool = (Boolean) getField(obj, "u7")) == null || !bool.booleanValue()) {
            return;
        }
        String str = (String) getField(obj, "n7");
        String str2 = (String) getField(obj, "w7");
        if (str == null || str2 == null || RecallOriginal.isRecallRow(obj)) {
            return;
        }
        setField(obj, "n7", str2);
        setField(obj, "w7", str);
        setField(obj, "x7", null);
        setField(obj, "s7", null);
        setField(obj, "r7", null);
    }

    private static void injectTranslation(Object obj, String str, String str2, String str3) throws Exception {
        String strSubstring = "";
        if (ctorP7g != null && ctorO7g != null) {
            HashMap map = new HashMap();
            map.put(str3, ctorO7g.newInstance(str, ""));
            if (str2 == null || str2.length() == 0) {
                str2 = "vi";
            }
            setField(obj, "o3", ctorP7g.newInstance(str2, str3, Boolean.TRUE, map));
            return;
        }
        String str4 = origByVv3.get(obj);
        if (str4 == null) {
            String str5 = (String) getField(obj, "f");
            if (str5 != null) {
                strSubstring = (!injectedFallback.containsKey(obj) || str5.indexOf(10) <= 0) ? str5 : str5.substring(0, str5.indexOf(10));
            }
            origByVv3.put(obj, strSubstring);
            str4 = strSubstring;
        }
        if (str4.length() != 0) {
            str = str4 + "\n" + str;
        }
        setField(obj, "f", str);
        injectedFallback.put(obj, Boolean.TRUE);
    }

    private static boolean hasTranslation(Object obj) {
        if (obj == null) {
            return false;
        }
        if (injectedFallback.containsKey(obj)) {
            return true;
        }
        try {
            Object objCallMethod = callMethod(obj, "K3", new Object[0]);
            if ((objCallMethod instanceof Boolean) && ((Boolean) objCallMethod).booleanValue()) {
                return true;
            }
        } catch (Throwable th) {
        }
        try {
            Object field = getField(obj, "K3");
            if ((field instanceof Boolean) && ((Boolean) field).booleanValue()) {
                return true;
            }
        } catch (Throwable th2) {
        }
        try {
            return getField(obj, "o3") != null;
        } catch (Throwable th3) {
            return false;
        }
    }

    private static boolean hasValidTranslation(Object obj, String str) {
        Object field;
        if (obj == null) {
            return false;
        }
        if (injectedFallback.containsKey(obj)) {
            return true;
        }
        try {
            field = getField(obj, "o3");
        } catch (Throwable th) {
            field = null;
        }
        if (field == null) {
            return false;
        }
        try {
            Object field2 = getField(field, "d");
            if ((field2 instanceof Map) && !((Map) field2).isEmpty()) {
                Object next = ((Map) field2).get(str);
                if (next != null) {
                    Object field3 = getField(next, "a");
                    if (field3 instanceof String) {
                        return ((String) field3).trim().length() > 0;
                    }
                    Object field4 = getField(next, "b");
                    return (field4 instanceof String) && ((String) field4).trim().length() > 0;
                }
            }
        } catch (Throwable th2) {
        }
        return false;
    }

    private static String detectedLang(Object obj) {
        try {
            Object objCallMethod = callMethod(obj, "z1", new Object[0]);
            if ((objCallMethod instanceof String) && ((String) objCallMethod).length() > 0) {
                return (String) objCallMethod;
            }
            Object field = getField(obj, "z1");
            if ((field instanceof String) && ((String) field).length() > 0) {
                return (String) field;
            }
            return "vi";
        } catch (Throwable th) {
            return "vi";
        }
    }

    private static void injectRecalledLine(Object obj, Object obj2, String str) {
        String str2;
        if (obj2 == null || str == null) {
            return;
        }
        try {
            if (str.trim().length() == 0 || hasTranslation(obj2)) {
                return;
            }
            TranslateConfig translateConfigLoadForHookFresh = TranslateConfig.loadForHookFresh();
            String str3 = "zh";
            if (translateConfigLoadForHookFresh == null || translateConfigLoadForHookFresh.incomingTargetLang == null || translateConfigLoadForHookFresh.incomingTargetLang.length() <= 0) {
                str2 = "zh";
            } else {
                str2 = translateConfigLoadForHookFresh.incomingTargetLang;
            }
            if (!containsHan(str)) {
                str3 = "vi";
            }
            injectTranslation(obj2, str, str3, str2);
            if (obj != null) {
                callMethod(obj, "setMessage", obj2);
            }
            Log.i("ZALO-ZH", "inject recalled line: target=" + str2 + " len=" + str.length());
        } catch (Throwable th) {
            Log.w("ZALO-ZH", "inject recalled fail: " + th);
        }
    }

    private static boolean isNumeric(Class<?> cls) {
        return cls == Integer.TYPE || cls == Integer.class || cls == Long.TYPE || cls == Long.class || cls == Byte.TYPE || cls == Byte.class || cls == Short.TYPE || cls == Short.class;
    }

    private static Object coerce(Class<?> cls, long j) {
        if (cls == Integer.TYPE || cls == Integer.class) {
            return Integer.valueOf((int) j);
        }
        if (cls == Long.TYPE || cls == Long.class) {
            return Long.valueOf(j);
        }
        if (cls == Byte.TYPE || cls == Byte.class) {
            return Byte.valueOf((byte) j);
        }
        if (cls == Short.TYPE || cls == Short.class) {
            return Short.valueOf((short) j);
        }
        return Integer.valueOf((int) j);
    }

    private static void demoteRecallType(Object obj) {
        try {
            Field[] declaredFields = obj.getClass().getDeclaredFields();
            StringBuilder sb = new StringBuilder();
            int i = 0;
            for (Field field : declaredFields) {
                Class<?> type = field.getType();
                if (isNumeric(type)) {
                    try {
                        field.setAccessible(true);
                        Object obj2 = field.get(obj);
                        if (obj2 != null) {
                            long jLongValue = ((Number) obj2).longValue();
                            if (sb.length() < 300) {
                                sb.append(field.getName()).append('=').append(jLongValue).append(' ');
                            }
                            if (jLongValue == 36) {
                                field.set(obj, coerce(type, 0L));
                                i++;
                                Log.i("ZALO-ZH", "demote recall type: field=" + field.getName() + " 36->0");
                            }
                        }
                    } catch (Throwable th) {
                    }
                }
            }
            if (i == 0) {
                Log.i("ZALO-ZH", "demote: no field==36; numeric={" + ((Object) sb) + "}");
            }
        } catch (Throwable th2) {
        }
    }

    private static boolean looksLikeRecallPlaceholder(String str) {
        if (str == null) {
            return false;
        }
        String lowerCase = str.trim().toLowerCase();
        if (lowerCase.length() == 0 || lowerCase.length() > 60) {
            return false;
        }
        return lowerCase.contains("撤回") || lowerCase.contains("已撤") || lowerCase.contains("thu hồi") || lowerCase.contains("recall") || lowerCase.contains("unsend") || lowerCase.contains("đã xóa");
    }

    /* JADX WARN: Code duplicated, block: B:56:0x0087 A[Catch: all -> 0x009b, TryCatch #5 {, blocks: (B:54:0x007d, B:56:0x0087, B:57:0x008c, B:58:0x0091), top: B:81:0x007d }] */
    /* JADX WARN: Code duplicated, block: B:62:0x0099  */
    /* JADX WARN: Code duplicated, block: B:81:0x007d A[EXC_TOP_SPLITTER, SYNTHETIC] */
    /* JADX WARN: Code duplicated, block: B:86:? A[RETURN, SYNTHETIC] */
    private static String resolveThreadName(Context context, String str) {
        SQLiteDatabase sQLiteDatabaseOpenDatabase;
        Cursor cursorRawQuery;
        String string;
        String str2 = null;
        if (str == null || str.length() == 0) {
            return null;
        }
        synchronized (THREAD_NAME_CACHE) {
            String str3 = THREAD_NAME_CACHE.get(str);
            if (str3 != null) {
                if (str3.length() != 0) {
                    str2 = str3;
                }
                return str2;
            }
            String strTrim = "";
            try {
                try {
                    sQLiteDatabaseOpenDatabase = SQLiteDatabase.openDatabase("/data/data/com.zing.zalo/databases/zalo_x_1.db", null, 1);
                    try {
                        cursorRawQuery = sQLiteDatabaseOpenDatabase.rawQuery("SELECT displayName FROM new_messages_2 WHERE uid = ?", new String[]{str});
                        if (cursorRawQuery != null) {
                            try {
                                if (cursorRawQuery.moveToFirst() && (string = cursorRawQuery.getString(0)) != null && string.trim().length() > 0) {
                                    strTrim = string.trim();
                                }
                            } catch (Throwable th) {
                                if (cursorRawQuery != null) {
                                    try {
                                        cursorRawQuery.close();
                                    } catch (Throwable th2) {
                                    }
                                }
                                if (sQLiteDatabaseOpenDatabase != null) {
                                    sQLiteDatabaseOpenDatabase.close();
                                }
                                synchronized (THREAD_NAME_CACHE) {
                                    if (THREAD_NAME_CACHE.size() > 200) {
                                        THREAD_NAME_CACHE.clear();
                                    }
                                    THREAD_NAME_CACHE.put(str, strTrim);
                                    if (strTrim.length() == 0) {
                                        return null;
                                    }
                                    return strTrim;
                                }
                            }
                        }
                        if (cursorRawQuery != null) {
                            try {
                                cursorRawQuery.close();
                            } catch (Throwable th3) {
                            }
                        }
                        if (sQLiteDatabaseOpenDatabase != null) {
                            sQLiteDatabaseOpenDatabase.close();
                        }
                    } catch (Throwable th4) {
                        cursorRawQuery = null;
                    }
                } catch (Throwable th5) {
                }
            } catch (Throwable th6) {
                sQLiteDatabaseOpenDatabase = null;
                cursorRawQuery = null;
            }
            synchronized (THREAD_NAME_CACHE) {
                if (THREAD_NAME_CACHE.size() > 200) {
                    THREAD_NAME_CACHE.clear();
                }
                THREAD_NAME_CACHE.put(str, strTrim);
            }
            if (strTrim.length() == 0) {
                return null;
            }
            return strTrim;
        }
    }

    private static void archiveMessage(Object obj, Object obj2) {
        Object field;
        String strMessageKey;
        Context context;
        if (obj2 == null) {
            return;
        }
        try {
            String str = (String) getField(obj2, "f");
            if (str != null && str.trim().length() != 0 && !RecallOriginal.isRecalledMessage(obj2) && (field = getField(obj2, "b")) != null && (strMessageKey = messageKey(field)) != null && strMessageKey.length() != 0) {
                String str2 = (String) getField(field, "c");
                String str3 = (String) getField(obj2, "c");
                if (obj instanceof View) {
                    try {
                        context = ((View) obj).getContext();
                    } catch (Throwable th) {
                        context = null;
                    }
                } else {
                    context = null;
                }
                if (context == null) {
                    context = HostContext.get();
                }
                if (context == null) {
                    return;
                }
                final Context appCtx = context.getApplicationContext() == null ? context : context.getApplicationContext();
                final String threadId = str2 == null ? "" : str2;
                final String sender = str3 == null ? "" : str3;
                final String msgKey = strMessageKey;
                final String content = str;
                final int seq = RecallOriginal.seqOf(obj2);
                final String cliId = RecallOriginal.cliMsgIdOf(obj2);
                final long ts = System.currentTimeMillis();
                ARCHIVE_POOL.execute(new Runnable() {
                    @Override public void run() {
                        try {
                            String threadName = resolveThreadName(appCtx, threadId);
                            Intent intent = new Intent(ArchiveReceiver.ACTION_ARCHIVE_MSG);
                            intent.setClassName("com.zalocn", "com.zalocn.ArchiveReceiver");
                            intent.putExtra("threadId", threadId);
                            intent.putExtra("threadName", threadName == null ? "" : threadName);
                            intent.putExtra("sender", sender);
                            intent.putExtra("msgId", msgKey);
                            intent.putExtra("content", content);
                            intent.putExtra("timestamp", ts);
                            intent.putExtra("seq", seq);
                            intent.putExtra("cliMsgId", cliId);
                            com.translationandroid.ipc.SecureConfigIpc.sendBroadcastWithIdentity(appCtx, intent);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
        } catch (Throwable th2) {
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static String messageKey(Object obj) {
        if (obj == null) return null;
        try {
            Object objCallMethod = callMethod(obj, "f1", new Object[0]);
            if ((objCallMethod instanceof String) && ((String) objCallMethod).length() > 0) {
                return (String) objCallMethod;
            }
        } catch (Throwable ignored) {
            // Obfuscated getter may disappear between host releases. Still use stable ID fields.
        }
        try {
            String str = (String) getField(obj, "a");
            String str2 = (String) getField(obj, "c");
            if (str != null && !str.isEmpty() && str2 != null) {
                return str2 + "|" + str;
            }
            String clientId = (String) getField(obj, "b");
            if (clientId != null && !clientId.isEmpty() && str2 != null) {
                return str2 + "|client:" + clientId;
            }
            return null;
        } catch (Throwable th) {
            return null;
        }
    }

    private static void installMenuHook(XC_LoadPackage.LoadPackageParam loadPackageParam) throws Throwable {
        ClassLoader classLoader = loadPackageParam.classLoader;
        clsMenuView = Class.forName("com.zing.zalo.ui.chat.contextmenu.MessageContextMenuView", false, classLoader);
        String[] strArr = {"u56", "zag", "lnh"};
        String[] strArr2 = {"b", "a"};
        for (int i = 0; i < 3; i++) {
            String str = strArr[i];
            clsU56 = firstClass(classLoader, str);
            if (clsU56 != null) {
                for (int i2 = 0; i2 < 2; i2++) {
                    try {
                        mU56b = clsU56.getMethod(strArr2[i2], Integer.TYPE, Integer.TYPE, Integer.TYPE, CharSequence.class);
                        break;
                    } catch (Throwable th) {
                    }
                }
                if (mU56b != null) {
                    XposedBridge.log("[ZALO-ZH] menu factory: " + str + "." + mU56b.getName() + " static=" + Modifier.isStatic(mU56b.getModifiers()));
                    break;
                }
            }
        }
        if (mU56b == null) {
            XposedBridge.log("[ZALO-ZH] menu factory not found, menu items disabled");
        }
        iconTranslate = staticInt("lkk", "zds_ic_translator_line_32", 0);
        colorB60 = staticInt("oik", "b60", 0);
        XposedBridge.log("[ZALO-ZH] menu G6 hook " + (HookUtil.hookDeep(clsMenuView, "G6", new Class[0], new XC_MethodHook() { // from class: com.zalocn.MessageHook.19
            protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                try {
                    MessageHook.onBeforeMenuRender(methodHookParam);
                } catch (Throwable th2) {
                    XposedBridge.log("[ZALO-ZH] onBeforeMenuRender error: " + th2);
                }
            }

            protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                try {
                    MessageHook.wireRetranslateClick(methodHookParam.thisObject);
                } catch (Throwable th2) {
                }
            }
        }) ? "installed" : "NOT installed"));
        try {
            Class<?> clsFirstClass = firstClass(classLoader, "wg2");
            if (clsFirstClass != null) {
                HookUtil.hookDeep(clsFirstClass, "onClick", new Class[]{View.class}, new XC_MethodHook() { // from class: com.zalocn.MessageHook.20
                    protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                        Object objFindMenuOwner;
                        String strMessageKey;
                        try {
                            View view = (View) methodHookParam.args[0];
                            if ((view instanceof TextView) && "重新翻译".contentEquals(((TextView) view).getText()) && (objFindMenuOwner = MessageHook.findMenuOwner(view)) != null) {
                                Object field = MessageHook.getField(objFindMenuOwner, "V1");
                                Object field2 = field == null ? null : MessageHook.getField(field, "b");
                                if (field2 != null) {
                                    strMessageKey = MessageHook.messageKey(field2);
                                } else {
                                    strMessageKey = null;
                                }
                                MessageHook.retranslate(objFindMenuOwner, field, field2, strMessageKey, MessageHook.storeFor(objFindMenuOwner));
                                methodHookParam.setResult((Object) null);
                            }
                        } catch (Throwable th2) {
                            XposedBridge.log("[ZALO-ZH] wg2 onClick hook error: " + th2);
                        }
                    }
                });
            }
        } catch (Throwable th2) {
            XposedBridge.log("[ZALO-ZH] wg2 hook install fail: " + th2);
        }
        Class<?> clsFirstClass2 = firstClass(classLoader, "ow3", "xt3");
        if (clsFirstClass2 == null) {
            XposedBridge.log("[ZALO-ZH] C6 param class not found, menu click hook skipped");
        } else {
            HookUtil.hookDeep(clsMenuView, "C6", new Class[]{Integer.TYPE, clsVv3, clsFirstClass2, Boolean.TYPE}, new XC_MethodHook() { // from class: com.zalocn.MessageHook.21
                protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        if (methodHookParam.args.length > 0) {
                            Object obj = methodHookParam.args[0];
                        }
                        if (MessageHook.onMenuClick(methodHookParam)) {
                            methodHookParam.setResult((Object) null);
                        }
                    } catch (Throwable th3) {
                        XposedBridge.log("[ZALO-ZH] onMenuClick error: " + th3);
                    }
                }
            });
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static Object findMenuOwner(View view) {
        for (int i = 0; i < 15 && view != null; i++) {
            try {
                if (clsMenuView != null && clsMenuView.isInstance(view)) {
                    return view;
                }
                Object parent = view.getParent();
                view = parent instanceof View ? (View) parent : null;
            } catch (Throwable th) {
            }
        }
        return null;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void wireRetranslateClick(final Object obj) {
        if (obj instanceof View) {
            final View view = (View) obj;
            view.post(new Runnable() { // from class: com.zalocn.MessageHook.22
                @Override // java.lang.Runnable
                public void run() {
                    try {
                        MessageHook.wireTextClick(view, obj);
                    } catch (Throwable th) {
                    }
                }
            });
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void wireTextClick(View view, final Object obj) {
        TextView textView;
        CharSequence text;
        if ((view instanceof TextView) && (text = (textView = (TextView) view).getText()) != null && "重新翻译".contentEquals(text)) {
            textView.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.MessageHook.23
                @Override // android.view.View.OnClickListener
                public void onClick(View view2) {
                    try {
                        Object field = MessageHook.getField(obj, "V1");
                        String strMessageKey = null;
                        Object field2 = field == null ? null : MessageHook.getField(field, "b");
                        if (field2 != null) {
                            strMessageKey = MessageHook.messageKey(field2);
                        }
                        MessageHook.retranslate(obj, field, field2, strMessageKey, MessageHook.storeFor(obj));
                    } catch (Throwable th) {
                        XposedBridge.log("[ZALO-ZH] retranslate click error: " + th);
                    }
                }
            });
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup viewGroup = (ViewGroup) view;
            for (int i = 0; i < viewGroup.getChildCount(); i++) {
                wireTextClick(viewGroup.getChildAt(i), obj);
            }
        }
    }

    private static Object makeMenuItem(int i, int i2, int i3, CharSequence charSequence, Context context) {
        try {
            return Class.forName("b96", false, zaloCl).getConstructor(Integer.TYPE, String.class, Integer.TYPE).newInstance(Integer.valueOf(i), charSequence == null ? "" : charSequence.toString(), Integer.valueOf(i2));
        } catch (Throwable th) {
            if (mU56b == null) {
                return null;
            }
            try {
                if (Modifier.isStatic(mU56b.getModifiers())) {
                    return mU56b.invoke(null, Integer.valueOf(i), Integer.valueOf(i2), Integer.valueOf(i3), charSequence);
                }
                if (menuFactoryInstance == null) {
                    synchronized (MessageHook.class) {
                        if (menuFactoryInstance == null) {
                            menuFactoryInstance = mU56b.getDeclaringClass().getConstructor(Context.class).newInstance(context);
                        }
                    }
                }
                return mU56b.invoke(menuFactoryInstance, Integer.valueOf(i), Integer.valueOf(i2), Integer.valueOf(i3), charSequence);
            } catch (Throwable th2) {
                return null;
            }
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void onBeforeMenuRender(XC_MethodHook.MethodHookParam methodHookParam) throws Exception {
        Object field;
        String str;
        Context context;
        if (mU56b == null) {
            return;
        }
        Object obj = methodHookParam.thisObject;
        if (menusDone.containsKey(obj) || (field = getField(obj, "V1")) == null || (str = (String) getField(field, "f")) == null || str.length() == 0) {
            return;
        }
        Object field2 = getField(field, "o3");
        boolean zHasTranslation = hasTranslation(field);
        try {
            context = (Context) callMethod(obj, "getContext", new Object[0]);
        } catch (Throwable th) {
            context = null;
        }
        ArrayList arrayList = new ArrayList();
        if (field2 != null) {
            Object objMakeMenuItem = makeMenuItem(zHasTranslation ? MENU_SHOW_ORIGINAL : MENU_SHOW_TRANSLATED, iconTranslate, colorB60, zHasTranslation ? "隐藏译文" : "显示译文", context);
            if (objMakeMenuItem != null) {
                arrayList.add(objMakeMenuItem);
            }
        }
        if (!arrayList.isEmpty()) {
            Object field3 = getField(obj, "X1");
            if (field3 instanceof List) {
                ((List) field3).addAll(arrayList);
                menusDone.put(obj, Boolean.TRUE);
            }
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static boolean onMenuClick(XC_MethodHook.MethodHookParam methodHookParam) throws Exception {
        String strMessageKey;
        int iIntValue = ((Integer) methodHookParam.args[0]).intValue();
        if (iIntValue != MENU_SHOW_ORIGINAL && iIntValue != MENU_SHOW_TRANSLATED && iIntValue != MENU_RETRANSLATE) {
            return false;
        }
        Object obj = methodHookParam.thisObject;
        Object obj2 = methodHookParam.args[1];
        if (obj2 == null) {
            return true;
        }
        TranslateStore translateStoreStoreFor = storeFor(obj);
        Object field = getField(obj2, "b");
        if (field == null) {
            strMessageKey = null;
        } else {
            strMessageKey = messageKey(field);
        }
        if (iIntValue == MENU_RETRANSLATE) {
            retranslate(obj, obj2, field, strMessageKey, translateStoreStoreFor);
            return true;
        }
        if (iIntValue == MENU_SHOW_ORIGINAL) {
            Object field2 = getField(obj2, "o3");
            if (field2 != null) {
                setField(field2, "c", Boolean.FALSE);
            }
            if (translateStoreStoreFor != null && strMessageKey != null) {
                translateStoreStoreFor.setHidden(strMessageKey, true);
            }
            rebindChat(obj);
            return true;
        }
        if (iIntValue != MENU_SHOW_TRANSLATED) {
            return true;
        }
        Object field3 = getField(obj2, "o3");
        if (field3 != null) {
            setField(field3, "c", Boolean.TRUE);
        }
        if (translateStoreStoreFor != null && strMessageKey != null) {
            translateStoreStoreFor.setHidden(strMessageKey, false);
        }
        rebindChat(obj);
        return true;
    }

    private static void installRowClickHook() {
        XposedBridge.log("[ZALO-ZH] row click hook(View) " + (HookUtil.hookDeep(View.class, "dispatchTouchEvent", new Class[]{MotionEvent.class}, new XC_MethodHook() { // from class: com.zalocn.MessageHook.24
            protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                try {
                    int i = 0;
                    MotionEvent motionEvent = (MotionEvent) methodHookParam.args[0];
                    if (motionEvent != null && motionEvent.getAction() == 1) {
                        Object obj = methodHookParam.thisObject;
                        if (obj instanceof View) {
                            View view = (View) obj;
                            while (true) {
                                if (i < 12 && view != null) {
                                    if (MessageHook.clsChatRow != null && MessageHook.clsChatRow.isInstance(view)) {
                                        break;
                                    }
                                    Object parent = view.getParent();
                                    view = parent instanceof View ? (View) parent : null;
                                    i++;
                                } else {
                                    view = null;
                                    break;
                                }
                            }
                            if (view == null) {
                                return;
                            }
                            long jCurrentTimeMillis = System.currentTimeMillis();
                            if (view != MessageHook.lastTapView || jCurrentTimeMillis - MessageHook.lastTapMs >= 400) {
                                View unused = MessageHook.lastTapView = view;
                                long unused2 = MessageHook.lastTapMs = jCurrentTimeMillis;
                                MessageHook.onRowTranslateClick(view);
                            }
                        }
                    }
                } catch (Throwable th) {
                }
            }
        }) ? "installed" : "FAILED"));
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void onRowTranslateClick(View view) throws Exception {
        Object field;
        String strMessageKey;
        TranslateConfig translateConfigLoadForHookFresh;
        String str;
        Object objCallMethod = callMethod(view, "getMessage", new Object[0]);
        if (objCallMethod == null || (field = getField(objCallMethod, "b")) == null || (strMessageKey = messageKey(field)) == null || (translateConfigLoadForHookFresh = TranslateConfig.loadForHookFresh()) == null) {
            return;
        }
        String str2 = (translateConfigLoadForHookFresh.incomingTargetLang == null || translateConfigLoadForHookFresh.incomingTargetLang.length() <= 0) ? "zh" : translateConfigLoadForHookFresh.incomingTargetLang;
        String strSubstring = (String) getField(objCallMethod, "f");
        if (strSubstring == null || strSubstring.trim().length() < 2) {
            return;
        }
        if (!translateConfigLoadForHookFresh.hasApi()) {
            Toast.makeText(view.getContext(), "请先在设置里配置翻译引擎", 0).show();
            return;
        }
        TranslateStore translateStoreStoreFor = storeFor(view);
        if (!injectedFallback.containsKey(objCallMethod)) {
            str = strSubstring;
        } else {
            String str3 = origByVv3.get(objCallMethod);
            if (str3 != null) {
                setField(objCallMethod, "f", str3);
                strSubstring = str3;
            } else {
                int iIndexOf = strSubstring.indexOf(10);
                if (iIndexOf > 0) {
                    strSubstring = strSubstring.substring(0, iIndexOf);
                    setField(objCallMethod, "f", strSubstring);
                }
            }
            injectedFallback.remove(objCallMethod);
            str = strSubstring;
        }
        if (translateStoreStoreFor != null) {
            translateStoreStoreFor.removeCached(str, "auto", str2);
        }
        forceRefresh.put(objCallMethod, Boolean.TRUE);
        if (enqueueTranslation(view, objCallMethod, field, strMessageKey, str, (String) getField(field, "c"), detectedLang(objCallMethod), -1L, str2, true)) {
            Toast.makeText(view.getContext(), "正在翻译…", 0).show();
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void retranslate(Object obj, Object obj2, Object obj3, String str, TranslateStore translateStore) {
        int iIndexOf;
        try {
            TranslateConfig translateConfigLoadForHookFresh = TranslateConfig.loadForHookFresh();
            if (translateConfigLoadForHookFresh != null && translateConfigLoadForHookFresh.enabled && translateConfigLoadForHookFresh.hasApi()) {
                String str2 = (translateConfigLoadForHookFresh.incomingTargetLang == null || translateConfigLoadForHookFresh.incomingTargetLang.length() <= 0) ? "zh" : translateConfigLoadForHookFresh.incomingTargetLang;
                String strSubstring = (String) getField(obj2, "f");
                if (injectedFallback.containsKey(obj2)) {
                    String str3 = origByVv3.get(obj2);
                    if (str3 != null) {
                        setField(obj2, "f", str3);
                        strSubstring = str3;
                    } else if (strSubstring != null && (iIndexOf = strSubstring.indexOf(10)) > 0) {
                        strSubstring = strSubstring.substring(0, iIndexOf);
                        setField(obj2, "f", strSubstring);
                    }
                    injectedFallback.remove(obj2);
                }
                setField(obj2, "o3", null);
                if (translateStore != null && strSubstring != null) {
                    translateStore.removeCached(strSubstring, "auto", str2);
                    translateStore.setHidden(str, false);
                }
                Object objFindRowForMessage = findRowForMessage(obj3);
                if (objFindRowForMessage != null) {
                    String str4 = (String) getField(obj2, "f");
                    String str5 = (String) getField(obj3, "c");
                    inFlight.remove(str);
                    enqueueTranslation(objFindRowForMessage, obj2, obj3, str, str4, str5, detectedLang(obj2), -1L, str2, true);
                }
                rebindChat(obj);
                XposedBridge.log("[ZALO-ZH] retranslate requested key=" + str);
            }
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] retranslate fail: " + th);
        }
    }

    private static Object findRowForMessage(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            for (Map.Entry<View, RowInfo> entry : rowByView.entrySet()) {
                RowInfo value = entry.getValue();
                if (value != null && value.msgId != null && value.msgId.equals(obj)) {
                    return entry.getKey();
                }
            }
        } catch (Throwable th) {
        }
        return null;
    }

    private static void rebindChat(final Object obj) {
        mainHandler().post(new Runnable() { // from class: com.zalocn.MessageHook.25
            @Override // java.lang.Runnable
            public void run() {
                Object field;
                try {
                    Object field2 = MessageHook.getField(obj, "T1");
                    if (field2 != null && (field = MessageHook.getField(field2, "J1")) != null) {
                        MessageHook.callMethod(field, "notifyDataSetChanged", new Object[0]);
                    }
                } catch (Throwable th) {
                    XposedBridge.log("[ZALO-ZH] rebindChat fail: " + th);
                }
            }
        });
    }

    private static void installTranslateButton(XC_LoadPackage.LoadPackageParam loadPackageParam) throws Throwable {
        Constructor<?> constructor;
        ClassLoader classLoader = loadPackageParam.classLoader;
        if (clsChatView == null) {
            clsChatView = Class.forName("com.zing.zalo.ui.chat.ChatView", false, classLoader);
        }
        if (clsChatInputBar == null) {
            clsChatInputBar = Class.forName("com.zing.zalo.ui.chat.widget.inputbar.ChatInputBar", false, classLoader);
        }
        Class<?> cls = clsChatInputBar;
        try {
            Constructor<?>[] declaredConstructors = cls.getDeclaredConstructors();
            int length = declaredConstructors.length;
            int i = 0;
            while (true) {
                if (i >= length) {
                    constructor = null;
                    break;
                }
                constructor = declaredConstructors[i];
                if (constructor.getParameterTypes().length == CONTEXT_SIZE) {
                    break;
                } else {
                    i++;
                }
            }
            if (constructor != null) {
                Class<?>[] parameterTypes = constructor.getParameterTypes();
                Object[] objArr = new Object[parameterTypes.length + 1];
                for (int i2 = 0; i2 < parameterTypes.length; i2++) {
                    objArr[i2] = parameterTypes[i2];
                }
                objArr[parameterTypes.length] = new XC_MethodHook() { // from class: com.zalocn.MessageHook.26
                    protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                        try {
                            MessageHook.attachTranslateButton(methodHookParam.thisObject);
                        } catch (Throwable th) {
                            XposedBridge.log("[ZALO-ZH] attachTranslateButton error: " + th);
                        }
                    }
                };
                XposedHelpers.findAndHookConstructor(cls, objArr);
            } else {
                XposedBridge.log("[ZALO-ZH] translate button: no 5-arg ctor found");
            }
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] translate button ctor hook fail: " + th);
        }
        if (!HookUtil.hookDeep(cls, "onAttachedToWindow", new Class[0], new XC_MethodHook() { // from class: com.zalocn.MessageHook.27
            protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                try {
                    MessageHook.attachTranslateButton(methodHookParam.thisObject);
                } catch (Throwable th2) {
                    XposedBridge.log("[ZALO-ZH] attachTranslateButton error: " + th2);
                }
            }
        })) {
            XposedBridge.log("[ZALO-ZH] onAttachedToWindow hook unavailable (ctor hook still active)");
        }
        XposedBridge.log("[ZALO-ZH] ChatInputBar translate button hook installed");
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void attachTranslateButton(Object obj) throws Exception {
        if (obj == null || translateBtnDone.containsKey(obj)) {
            return;
        }
        if (clsChatInputBar != null && !clsChatInputBar.isInstance(obj)) {
            return;
        }
        Object field = getField(obj, "a");
        Object field2 = getField(obj, "i");
        Object field3 = getField(obj, "q");
        if (!(field instanceof ViewGroup) || !(field2 instanceof View) || !(field3 instanceof View)) {
            return;
        }
        ViewGroup viewGroup = (ViewGroup) field;
        final View view = (View) field2;
        View view2 = (View) field3;
        Context context = viewGroup.getContext();
        int iDp = 0;
        try {
            ViewGroup.LayoutParams layoutParams = view2.getLayoutParams();
            if (layoutParams != null) {
                iDp = layoutParams.width;
            }
        } catch (Throwable th) {
        }
        if (iDp <= 0) {
            iDp = dp(context, 48);
        }
        int iDp2 = dp(context, 8);
        int iDp3 = dp(context, 40);
        int iDp4 = dp(context, 32);
        final TextView textView = new TextView(context);
        textView.setText("译");
        textView.setTextSize(2, 14.0f);
        textView.setTextColor(-1);
        textView.setGravity(17);
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setColor(Colors.L_ACCENT);
        gradientDrawable.setCornerRadius(dp(context, MAX_IN_FLIGHT));
        textView.setBackground(gradientDrawable);
        FrameLayout.LayoutParams layoutParams2 = new FrameLayout.LayoutParams(iDp3, iDp4, 8388629);
        layoutParams2.rightMargin = iDp + iDp2;
        viewGroup.addView(textView, layoutParams2);
        view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight() + iDp3 + (iDp2 * 2), view.getPaddingBottom());
        textView.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.MessageHook.28
            @Override // android.view.View.OnClickListener
            public void onClick(View view3) {
                MessageHook.onTranslateButtonClick(view, textView);
            }
        });
        translateBtnDone.put(obj, Boolean.TRUE);
        XposedBridge.log("[ZALO-ZH] translate button attached");
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void onTranslateButtonClick(final View view, final TextView textView) {
        try {
            TranslateConfig translateConfigLoadForHookFresh = TranslateConfig.loadForHookFresh();
            String str = (translateConfigLoadForHookFresh.outgoingTargetLang == null || translateConfigLoadForHookFresh.outgoingTargetLang.length() <= 0) ? "vi" : translateConfigLoadForHookFresh.outgoingTargetLang;
            if ("zh".equals(str)) {
                Toast.makeText(view.getContext(), "默认语言就是中文，无需翻译", 0).show();
                return;
            }
            CharSequence charSequence = (CharSequence) callMethod(view, "getText", new Object[0]);
            final String string = charSequence == null ? "" : charSequence.toString();
            if (string.trim().length() == 0) {
                Toast.makeText(view.getContext(), "输入框是空的", 0).show();
                return;
            }
            if (!containsHan(string)) {
                Toast.makeText(view.getContext(), "输入已是" + TranslateConfig.targetLangName(str) + "，无需翻译", 0).show();
                return;
            }
            if ("ai".equals(translateConfigLoadForHookFresh.engine) && !translateConfigLoadForHookFresh.hasApi()) {
                Toast.makeText(view.getContext(), "请先在“Zalo中文增强模块设置”里填 API 地址和模型", 1).show();
                return;
            }
            Object objFindChatViewAncestor = findChatViewAncestor(view);
            final int iIdentityHashCode = objFindChatViewAncestor != null ? System.identityHashCode(objFindChatViewAncestor) : System.identityHashCode(view);
            if (translatingInputs.contains(Integer.valueOf(iIdentityHashCode))) {
                return;
            }
            translatingInputs.add(Integer.valueOf(iIdentityHashCode));
            textView.setEnabled(false);
            textView.setText("…");
            final Context context = view.getContext();
            final String str2 = objFindChatViewAncestor != null ? threadByChatView.get(objFindChatViewAncestor) : null;
            TRANSLATE_POOL.execute(new Runnable() { // from class: com.zalocn.MessageHook.29
                @Override // java.lang.Runnable
                public void run() {
                    TranslateConfig translateConfigLoadForHookFresh2 = TranslateConfig.loadForHookFresh();
                    final String str3 = (translateConfigLoadForHookFresh2.outgoingTargetLang == null || translateConfigLoadForHookFresh2.outgoingTargetLang.length() <= 0) ? "vi" : translateConfigLoadForHookFresh2.outgoingTargetLang;
                    final String strTranslate = TransRouter.translate(translateConfigLoadForHookFresh2, string, "zh", str3, MessageHook.recentContext(str2, string));
                    MessageHook.mainHandler().post(new Runnable() { // from class: com.zalocn.MessageHook.29.1
                        @Override // java.lang.Runnable
                        public void run() {
                            MessageHook.translatingInputs.remove(Integer.valueOf(iIdentityHashCode));
                            textView.setEnabled(true);
                            textView.setText("译");
                            try {
                                CharSequence charSequence2 = (CharSequence) MessageHook.callMethod(view, "getText", new Object[0]);
                                String currentInput = charSequence2 == null ? "" : charSequence2.toString();
                                if (strTranslate != null) {
                                    OutgoingTranslationController.DraftResult draft = OutgoingTranslationController.resolveDraftUpdate(
                                            string, currentInput, strTranslate, TranslateConfig.loadForHookFresh().inputKeepOriginal);
                                    if (!draft.applied) {
                                        return;
                                    }
                                    MessageHook.replaceInputText(view, draft.textToSet);
                                    TranslateStore translateStoreStoreFor = MessageHook.storeFor(view);
                                    if (translateStoreStoreFor != null) {
                                        translateStoreStoreFor.putCached(string, "zh", str3, strTranslate);
                                        return;
                                    }
                                    return;
                                }
                                if (!string.equals(currentInput)) {
                                    return;
                                }
                                Toast.makeText(context, "翻译失败，请重试", 0).show();
                            } catch (Throwable th) {
                                XposedBridge.log("[ZALO-ZH] translate-button apply error: " + th);
                            }
                        }
                    });
                }
            });
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] onTranslateButtonClick error: " + th);
        }
    }

    private static int dp(Context context, int i) {
        return (int) TypedValue.applyDimension(1, i, context.getResources().getDisplayMetrics());
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void replaceInputText(Object obj, String str) {
        try {
            Editable editable = (Editable) callMethod(obj, "getText", new Object[0]);
            editable.replace(0, editable.length(), str);
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] replaceInputText fail: " + th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static Handler mainHandler() {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }
        return mainHandler;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static TranslateStore storeFor(Object obj) {
        Context context;
        try {
            if (store == null && (context = ((View) obj).getContext()) != null) {
                store = new TranslateStore(context.getApplicationContext());
            }
            return store;
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] storeFor fail: " + th);
            return null;
        }
    }

    private static Object findChatViewAncestor(View view) {
        for (int i = 0; i < 12 && view != null; i++) {
            try {
                if (clsChatView != null && clsChatView.isInstance(view)) {
                    return view;
                }
                Object parent = view.getParent();
                view = parent instanceof View ? (View) parent : null;
            } catch (Throwable th) {
            }
        }
        return null;
    }

    private static class CtxEntry {
        final long seq;
        final String text;

        CtxEntry(long j, String str) {
            this.seq = j;
            this.text = str;
        }
    }

    private static void recordRecent(String str, String str2, String str3) {
        if (str == null || str2 == null || str3 == null) {
            return;
        }
        LinkedHashMap<String, CtxEntry> linkedHashMap = recentByThread.get(str);
        if (linkedHashMap == null) {
            if (recentByThread.size() >= 8) {
                Iterator<String> it = recentByThread.keySet().iterator();
                String next = it.hasNext() ? it.next() : null;
                if (next != null) {
                    recentByThread.remove(next);
                }
            }
            linkedHashMap = new LinkedHashMap<>();
            recentByThread.put(str, linkedHashMap);
        }
        synchronized (linkedHashMap) {
            if (linkedHashMap.containsKey(str2)) {
                return;
            }
            linkedHashMap.put(str2, new CtxEntry(ctxSeq.incrementAndGet(), str3));
            while (linkedHashMap.size() > CONTEXT_SIZE) {
                Iterator<String> it2 = linkedHashMap.keySet().iterator();
                String next2 = it2.hasNext() ? it2.next() : null;
                if (next2 == null) {
                    break;
                } else {
                    linkedHashMap.remove(next2);
                }
            }
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static String recentContext(String str, String str2) {
        LinkedHashMap<String, CtxEntry> linkedHashMap;
        ArrayList arrayList;
        if (str == null || (linkedHashMap = recentByThread.get(str)) == null || linkedHashMap.isEmpty()) {
            return null;
        }
        synchronized (linkedHashMap) {
            arrayList = new ArrayList(linkedHashMap.values());
        }
        Collections.sort(arrayList, new Comparator<CtxEntry>() { // from class: com.zalocn.MessageHook.30
            @Override // java.util.Comparator
            public int compare(CtxEntry ctxEntry, CtxEntry ctxEntry2) {
                if (ctxEntry.seq < ctxEntry2.seq) {
                    return -1;
                }
                return ctxEntry.seq > ctxEntry2.seq ? 1 : 0;
            }
        });
        StringBuilder sb = new StringBuilder();
        for (int iMax = Math.max(0, arrayList.size() - 5); iMax < arrayList.size(); iMax++) {
            String str3 = ((CtxEntry) arrayList.get(iMax)).text;
            if (str2 == null || !str2.equals(str3)) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(str3);
            }
        }
        if (sb.length() == 0) {
            return null;
        }
        return sb.toString();
    }

    static boolean containsHan(String str) {
        int iCharCount = 0;
        while (iCharCount < str.length()) {
            int iCodePointAt = str.codePointAt(iCharCount);
            if (iCodePointAt >= 19968 && iCodePointAt <= 40959) {
                return true;
            }
            if (iCodePointAt >= 13312 && iCodePointAt <= 19903) {
                return true;
            }
            if (iCodePointAt >= 63744 && iCodePointAt <= 64255) {
                return true;
            }
            iCharCount += Character.charCount(iCodePointAt);
        }
        return false;
    }

    static Object callMethod(Object obj, String str, Object... objArr) throws Exception {
        Method method;
        Class<?> cls = obj.getClass();
        int i = 0;
        try {
            Class<?>[] clsArr = new Class[objArr.length];
            for (int i2 = 0; i2 < objArr.length; i2++) {
                clsArr[i2] = objArr[i2] == null ? Object.class : objArr[i2].getClass();
            }
            method = cls.getMethod(str, clsArr);
        } catch (NoSuchMethodException e) {
            Method[] declaredMethods = cls.getDeclaredMethods();
            int length = declaredMethods.length;
            while (true) {
                if (i >= length) {
                    method = null;
                    break;
                }
                Method method2 = declaredMethods[i];
                if (!method2.getName().equals(str) || method2.getParameterTypes().length != objArr.length) {
                    i++;
                } else {
                    method = method2;
                    break;
                }
            }
            if (method == null) {
                throw e;
            }
        }
        method.setAccessible(true);
        return method.invoke(obj, objArr);
    }

    static Object getField(Object obj, String str) {
        String strFieldName = ZaloCompatibility.fieldName(obj, str);
        try {
            return obj.getClass().getField(strFieldName).get(obj);
        } catch (Throwable th) {
            try {
                Field declaredField = obj.getClass().getDeclaredField(strFieldName);
                declaredField.setAccessible(true);
                return declaredField.get(obj);
            } catch (Throwable th2) {
                return null;
            }
        }
    }

    static void setField(Object obj, String str, Object obj2) throws Exception {
        String strFieldName = ZaloCompatibility.fieldName(obj, str);
        try {
            obj.getClass().getField(strFieldName).set(obj, obj2);
        } catch (Throwable th) {
            Field declaredField = obj.getClass().getDeclaredField(strFieldName);
            declaredField.setAccessible(true);
            declaredField.set(obj, obj2);
        }
    }

    static int staticInt(String str, String str2, int i) {
        try {
            return Class.forName(str, false, zaloCl).getField(str2).getInt(null);
        } catch (Throwable th) {
            try {
                Field declaredField = Class.forName(str, false, zaloCl).getDeclaredField(str2);
                declaredField.setAccessible(true);
                return declaredField.getInt(null);
            } catch (Throwable th2) {
                XposedBridge.log("[ZALO-ZH] staticInt " + str + "." + str2 + " fail");
                return i;
            }
        }
    }
}
