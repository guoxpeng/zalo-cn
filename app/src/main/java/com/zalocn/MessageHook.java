package com.zalocn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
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

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 消息实时翻译 hook（第一批 6 个功能的核心）。
 *
 * 依据：~/workspace/goals/zalo-localization/hidden_files/msg-render-rev/msg-render-path.md
 * （Zalo 26.11.01 静态逆向，只读分析）。
 *
 * 关键事实（不要按直觉改）：
 * - 气泡不是 TextView，是自绘 Canvas（ChatRowText extends ChatRowHasCaption extends
 *   ChatRow extends ViewGroup），文本经 StaticLayout 直接 onDraw。TextView.setText
 *   hook 对气泡正文无效。
 * - 混淆类都在默认包（无包名）：vv3 / p7g / o7g / mm4 / glk / lkk / oik / xt3 / u56
 *   等，Class.forName 用裸名；jadx 显示的 "defpackage" 只是反编译器的合成包名。
 * - Zalo 自带原生翻译：译文以 p7g 对象挂在消息 vv3.o3 上；I2() 读 N0()，有译文时主文本
 *   显示译文、原文进抽屉。模块在 I2() 之后把 n7/w7 对调，改成原文主文 + 译文进抽屉
 *   （原文在上、译文在下）。模块注入自己的译文走同一槽位，不碰原文 vv3.f；
 *   对调只改行上的 n7/w7/x7/s7/r7，不改消息对象。
 * - 翻译是异步的：回包时必须核对行当前消息 id（row.getMessage().b），行已被复用就丢弃。
 * - 长按菜单项是公开 ArrayList（MessageContextMenuView.X1），被按消息在 V1。
 * - 输入框是 ChatView.U1（ActionEditText）；发送键在 ChatInputBar，id 为
 *   glk.new_chat_input_btn_chat_send，点发送走 k000.v(-10, "csc_chatbar")。
 *
 * 安全：所有 hook 体都有 try/catch，任何异常只记日志，绝不让 Zalo 崩溃；
 * 翻译失败 = 显示原文，不改消息内容；无 API 配置时翻译功能静默不启用。
 */
public class MessageHook {

    static final String TAG = "[ZALO-ZH]";

    /** 长按菜单自定义项 id（0x7E 段，避开 Zalo 资源 id 的 0x7F 段与原生菜单 id）。 */
    static final int MENU_SHOW_ORIGINAL = 0x7E100001;
    static final int MENU_SHOW_TRANSLATED = 0x7E100002;
    /** 长按消息 -> 清旧译文/缓存并重新调用翻译。 */
    static final int MENU_RETRANSLATE = 0x7E100003;

    /** 每会话保留的最近原文条数（供 AI 上下文精确翻译）。 */
    private static final int CONTEXT_SIZE = 5;

    // ---- 反射缓存（init 时解析，失败则对应功能不装） ----
    private static volatile Class<?> clsVv3;
    private static volatile Class<?> clsP7g;
    private static volatile Class<?> clsO7g;
    /** 26.12.01 的标识类：gmg（h04.n3 的译文槽）、bmg（h04.o3 的译文槽）。
     *  只用来识别版本（存在 = 26.12.01），不注入。 */
    private static volatile Class<?> clsGmg;
    private static volatile Class<?> clsBmg;
    private static volatile Class<?> clsChatRow;
    private static volatile Class<?> clsChatRowText;
    private static volatile Class<?> clsUndoForProbe;

    /** HostContext 还没好时，等有 Context 再注册回填 receiver。 */
    private static volatile boolean pendingRestoreReceiver = false;

    /** 回填 receiver 是否已注册。 */
    private static volatile boolean restoreReceiverInstalled = false;
    private static volatile Class<?> clsChatView;
    private static volatile Class<?> clsMenuView;
    private static volatile Class<?> clsChatInputBar;
    private static volatile Class<?> clsU56;
    private static volatile Constructor<?> ctorP7g;
    private static volatile Constructor<?> ctorO7g;
    private static volatile Method mU56b;
    /** 新版菜单工厂 zag.a/lnh.a 是实例方法，缓存一个实例作 receiver。 */
    private static volatile Object menuFactoryInstance;
    private static volatile int iconTranslate = 0;
    private static volatile int colorB60 = 0;
    /**
     * 本机 uid：唯一可靠来源是 CoreUtility.i（ChatView.Na 用它与 vv3.c 比较
     * 判是不是自己发的；发送者字段另有 MessageId.d）。逆向文档与 jadx_out
     * 里没有更可靠的自身 uid 来源，也没有 vv3 的方向/是否自己发的标志字段，
     * 所以获取链只有这一环；拿不到时该条不做自发判定（直接按收到处理）。
     */
    private static volatile String selfUid;

    private static volatile TranslateStore store;
    private static volatile Handler mainHandler;

    /** 正在翻译中的消息键（防重复发请求）。 */
    private static final Set<String> inFlight = Collections.synchronizedSet(new HashSet<String>());
    /**
     * 新版本 Zalo 的 o7g 值类已变更，无法构造原生译文槽时用弱引用记下
     * 我们注入过译文的消息，避免重复翻译，也让长按菜单仍能显示“隐藏译文”。
     */
    private static final Map<Object, Boolean> injectedFallback =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    /** 按 vv3 保存纯原文，兜底注入时用，避免反复拆 f 污染原文。 */
    private static final Map<Object, String> origByVv3 =
            Collections.synchronizedMap(new WeakHashMap<Object, String>());
    /** 按消息 key 保存纯原文，避免反复从 f 拆译文导致原文被污染。 */
    private static final Map<String, String> origTexts =
            Collections.synchronizedMap(new HashMap<String, String>());
    /** 点消息强制重翻：标记这些消息，回包时允许覆盖已有译文且不清空旧译文。 */
    private static final Map<Object, Boolean> forceRefresh =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    /** 翻译失败重试次数（按消息键，避免无限重试）。 */
    private static final Map<String, Integer> failRetries =
            Collections.synchronizedMap(new HashMap<String, Integer>());
    /** 全模块共用的固定翻译线程池（接收/发送/短语现翻都走它，不再 new Thread）。 */
    private static final ExecutorService TRANSLATE_POOL = Executors.newFixedThreadPool(6);
    /** 手动点击翻译用独立线程池，避免被自动翻译队列拖慢。 */
    private static final ExecutorService MANUAL_POOL = Executors.newFixedThreadPool(2);
    /** 同时在途的翻译请求上限：超过时本次不发起，等用户滚动回来重新绑定时再触发。 */
    private static final int MAX_IN_FLIGHT = 16;
    /** 已挂上“译”按钮的输入栏（防重复加按钮；弱引用，输入栏回收即丢）。 */
    private static final Map<Object, Boolean> translateBtnDone =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    /** “译”按钮正在翻译中的输入栏身份（防连点：翻译中再点直接吞掉）。 */
    private static final Set<Integer> translatingInputs =
            Collections.synchronizedSet(new HashSet<Integer>());
    /** 行 -> 消息映射（滚动停下后补翻用；弱引用，行回收即丢）。 */
    private static final Map<View, RowInfo> rowByView =
            Collections.synchronizedMap(new WeakHashMap<View, RowInfo>());
    /** 聊天列表是否正在滚动：滚动中只读缓存、不发新翻译请求。 */
    private static volatile boolean listScrolling = false;
    /** 滚动代号：每次停下 +1，旧代号的排队任务执行前直接丢弃。 */
    private static final AtomicLong scrollGeneration = new AtomicLong(0);
    /** 已挂滚动监听的列表（防重复挂）。 */
    private static final Map<Object, Boolean> scrollListenersDone =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    /** 滚动监听接口类（找不到就降级回现有 setMessage 行为）。 */
    private static volatile Class<?> clsOnScrollListener;
    private static volatile boolean scrollListenerTried = false;
    /** 防抖中的停下补翻任务（新滚动事件到来时取消）。 */
    private static volatile Runnable pendingIdleRun = null;
    /** 最近一次真正滑动时间(ms)，超时兜底防止 listScrolling 永久 true 卡死自动翻译。 */
    private static volatile long lastScrollMoveAt = 0L;
    /** 定时补扫兜底：滚动监听类不可用时每 1.5s 扫一次当前可见未翻行。 */
    private static volatile Runnable periodicScanRun = null;
    private static final long PERIODIC_SCAN_MS = 600L;
    private static final long SCROLL_IDLE_TIMEOUT_MS = 1200L;
    /** 最近一次滚动的列表（弱引用；翻完一条后补翻下一批用）。 */
    private static volatile WeakReference<Object> lastRvRef = null;
    /** 已加过自定义项的长按菜单（防重复追加）。 */
    private static final Map<Object, Boolean> menusDone =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    /** 每会话最近原文：threadId -> (消息键 -> 条目)，按消息键去重。 */
    private static final Map<String, LinkedHashMap<String, CtxEntry>> recentByThread =
            Collections.synchronizedMap(new HashMap<String, LinkedHashMap<String, CtxEntry>>());
    /** 上下文条目全局递增序号（取最近 N 条时按序号取，不只依赖队列顺序）。 */
    private static final AtomicLong ctxSeq = new AtomicLong(0);
    /** ChatView -> 当前会话 threadId（发送侧翻译取上下文用；弱引用，视图回收即丢）。 */
    private static final Map<Object, String> threadByChatView =
            Collections.synchronizedMap(new WeakHashMap<Object, String>());

    private static volatile ClassLoader zaloCl;
    /** 点击去重：同一行短时间只处理一次（多类 hook 可能重复触发）。 */
    private static volatile long lastTapMs = 0L;
    private static volatile View lastTapView = null;

    public static void install(final XC_LoadPackage.LoadPackageParam lpparam) {
        zaloCl = lpparam.classLoader;
        try {
            installRowHook(lpparam);
            installRowClickHook();
        } catch (Throwable t) {
            XposedBridge.log(TAG + " installRowHook fail: " + t);
        }
        try {
            installMenuHook(lpparam);
        } catch (Throwable t) {
            XposedBridge.log(TAG + " installMenuHook fail: " + t);
        }
        try {
            installTranslateButton(lpparam);
        } catch (Throwable t) {
                XposedBridge.log(TAG + " installTranslateButton fail: " + t);
        }
        startPeriodicScan();
    }

    // ============================================================
    // 1. 接收翻译：ChatRow.setMessage(vv3) before
    // ============================================================

    private static void installRowHook(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        final ClassLoader cl = lpparam.classLoader;
        // 逐步解析，任何一步失败只禁用对应功能，绝不能中断整段安装（否则气泡 hook 装不上，
        // 自动翻译就直接失效）。
        // 消息对象类名随 Zalo 版本变化：26.11.12 起 vv3→ry3，26.12.01 起→h04。
        // 三个名字都试，老版本仍可用。
        clsVv3 = firstClass(cl, "h04", "ry3", "vv3");
        Class<?> clsMsgId = null;
        try {
            clsMsgId = Class.forName(
                    "com.zing.zalo.data.entity.chat.message.MessageId", false, cl);
        } catch (Throwable ignored) {
        }
        if (clsVv3 == null) {
            XposedBridge.log(TAG + " message class (h04/ry3/vv3) not found");
        }
        try {
            clsChatRow = Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRow", false, cl);
            clsChatRowText = Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRowText", false, cl);
            clsUndoForProbe = Class.forName(
                    "com.zing.zalo.ui.chat.chatrow.ChatRowUndo", false, cl);
        } catch (Throwable t) {
            XposedBridge.log(TAG + " ChatRow not found: " + t);
        }
        // 26.12.01 起原生译文槽改为「gmg 挂在 h04.n3 + fmg 值类」、o3 槽改为 bmg。
        // 我们用 gmg/bmg 类的存在与否来识别「是否 26.12.01」：
        //   - 26.12.01 上原生翻译渲染带「由 Zalo AI 翻译·更改语言」标签，会破坏
        //     「原文在上、译文在下、无标签」的效果，所以该版本改走 injectedFallback
        //     （译文直接拼进 f，气泡自绘成两行纯文本），不注入 n3/o3。
        //   - 26.11.x 及更早没有 gmg/bmg，仍走旧 o3（mdg/p7g）槽位。
        clsGmg = firstClass(cl, "gmg");
        clsBmg = firstClass(cl, "bmg");
        XposedBridge.log(TAG + " Zalo 26.12.01 detection: gmg=" + (clsGmg != null)
                + ", bmg=" + (clsBmg != null));
        // 旧版译文槽：p7g（26.11 之前）→ mdg（26.11.x）；26.12.01 已无此路径。
        // 保留解析只为老版本兼容，26.12.01 上拿不到也不影响（走 injectedFallback）。
        clsP7g = firstClass(cl, "mdg", "p7g");
        if (clsP7g != null) {
            ctorP7g = findTranslationCtor(clsP7g);
        }
        if (ctorP7g == null) {
            XposedBridge.log(TAG + " legacy translation slot ctor unavailable (expected on 26.12.01)");
        }
        // 旧版 o7g(String,String) 在新版已不存在；拿不到就走兜底显示，不中断其它 hook。
        clsO7g = firstClass(cl, "ldg", "o7g");
        if (clsO7g != null) {
            try {
                ctorO7g = clsO7g.getConstructor(String.class, String.class);
            } catch (Throwable ignored) {
                ctorO7g = null;
            }
        }
        try {
            RecallOriginal.setDx3Class(firstClass(cl, "dx3", "sy3"));
        } catch (Throwable ignored) {
        }
        if (clsVv3 == null || clsChatRow == null) {
            XposedBridge.log(TAG + " row hook skipped (missing core classes)");
            return;
        }
        try {
            Class<?> core = Class.forName("com.zing.zalocore.CoreUtility", false, cl);
            Field f = core.getField("i");
            Object v = f.get(null);
            if (v instanceof String) {
                selfUid = (String) v;
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " selfUid unknown, own-message echo heuristic active: " + t);
        }

        boolean rowHooked = HookUtil.hookDeep(clsChatRow, "setMessage", new Class<?>[]{clsVv3},
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            onBeforeSetMessage(param);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + " onBeforeSetMessage error: " + t);
                        }
                    }
                });
        XposedBridge.log(TAG + " ChatRow.setMessage hook " + (rowHooked ? "installed" : "NOT installed"));

        // [ZALOCN] 撤回气泡：让 I4() 对「已填好原文的撤回消息」返回 true。
        //   I4() = a3() && b3() && !K3()，撤回消息恒为 false（a3/b3 依赖消息级上下文字段 p3，
        //   撤回消息的 p3 为 null）。而 z2() 里 v5 = I4()，为 false 时不取抽屉原文，
        //   抽屉就是空的 —— 所以必须让它为 true，抽屉才会去读 w7。
        try {
            HookUtil.hookDeep(clsVv3, "I4", new Class<?>[0], new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (Boolean.TRUE.equals(param.getResult())) {
                            return;
                        }
                        if (RecallOriginal.hasOriginal(param.thisObject)) {
                            param.setResult(Boolean.TRUE);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            XposedBridge.log(TAG + " h04.I4 hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " h04.I4 hook fail: " + t);
        }

        // [ZALOCN] 撤回原文的跨进程回填：
        //   存档库在模块进程（com.zalocn），Zalo 进程读不到自己的目录以外，
        //   所以撤回时用广播向模块进程要原文，拿到后填进行对象并重绑刷新。
        installRestoreReceiver(null);

        // [ZALOCN] 消息一进入 Zalo 就存档 —— 不依赖渲染。
        //   对方发完很快撤回时，主号侧可能还没渲染就被撤了，
        //   渲染时存档就会漏掉这条，原文就再也找不回来。
        //   ry3.x5/v5 是 Zalo 解析消息的入口，在这里存档最及时。
        try {
            Class<?> clsJson = Class.forName("org.json.JSONObject", false, cl);
            // 【构造器是最全的入口】
            //   消息对象无论从实时推送、离线同步还是本地库读出来，
            //   都要先 new 一个 ry3。在构造器完成的那一刻存档，
            //   就抢在「撤回把原文清掉」之前把内容落盘。
            //   （之前只 hook 静态工厂 v5/x5/u5/w5，实测主号实时收消息不走这些。）
            HookUtil.hookDeep(clsVv3, "<init>",
                    new Class<?>[]{int.class, String.class, clsJson, boolean.class},
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                RecallOriginal.onMessageArrived(param.thisObject, "init-json");
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            HookUtil.hookDeep(clsVv3, "<init>",
                    new Class<?>[]{int.class, clsMsgId},
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                RecallOriginal.onMessageArrived(param.thisObject, "init-mid");
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            XposedBridge.log(TAG + " ry3 ctor hook installed");
            HookUtil.hookDeep(clsVv3, "v5", new Class<?>[]{clsJson}, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        RecallOriginal.onMessageArrived(param.getResult(), "v5");
                    } catch (Throwable ignored) {
                    }
                }
            });
            HookUtil.hookDeep(clsVv3, "x5", new Class<?>[]{clsMsgId, clsJson, long.class},
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                RecallOriginal.onMessageArrived(param.getResult(), "x5");
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            HookUtil.hookDeep(clsVv3, "u5", new Class<?>[]{int.class, String.class, String.class},
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                RecallOriginal.onMessageArrived(param.getResult(), "u5");
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            HookUtil.hookDeep(clsVv3, "w5", new Class<?>[]{String.class, String.class},
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                RecallOriginal.onMessageArrived(param.getResult(), "w5");
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            XposedBridge.log(TAG + " message parse hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " message parse hook fail: " + t);
        }

        // [ZALOCN] 被撤回的消息：在**撤回提示行**（ChatRowUndo）上显示「淡黄原文」。
        //
        // 【Zalo 的实际结构（会话库实测 + smali 实证，2026-12-10）】
        //   对方撤回一条消息后，主号侧的库里留下**两行**：
        //     原消息行  rowid=N   MsgType=0   MsgContent 原文完整保留
        //     撤回行    rowid=N+1 MsgType=36  内容空
        //   Zalo 用 ChatRowUndo 渲染 p==36 的撤回行（显示「消息被撤回」），
        //   用 ChatRowText 渲染 p==0 的正文行。
        //
        // 【为什么必须改 ChatRowUndo，不能改 ChatRowText】
        //   2026-12-10 曾经把这里改成 ChatRowText + 判据「p==0 && s==4」，
        //   结果**每一条对方发来的正常消息下面都被追加了一份淡黄原文**
        //   （用户反馈：正常的消息下面也多了一条黄色的复制）。
        //   根因：MsgStatus=4 的真实含义是「**对方发来的消息**」
        //   （ry3.smali:6268：R3() 判发送者是我则 s=3，否则 s=4），
        //   和「被撤回」毫无关系 —— s==4 精确等于「对方发的所有文本消息」。
        //
        // 【现在只挂 ChatRowUndo】
        //   ChatRowUndo 只用于渲染 p==36 的撤回提示行，
        //   在它上面改**不可能碰到任何正常消息**。
        try {
            HookUtil.hookDeep(clsUndoForProbe, "B2", new Class<?>[]{clsVv3}, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object msg = param.args[0];
                        // 撤回提示行：只有 p==36 的行才补原文，普通消息行绝不碰。
                        if (!RecallOriginal.isRecalledPrompt(msg)) {
                            // 只处理 p==36 的撤回提示行。
                            // 普通消息行（p==0）走的是 ChatRowText，根本不会进到这里。
                            return;
                        }
                        Object r = param.getResult();
                        if (!(r instanceof String) || ((String) r).length() == 0) {
                            return;
                        }
                        // 原文来源：
                        //   1) 撤回瞬间消息对象里还在（ry3.f）
                        //   2) 进程内缓存（之前从存档回填过的）
                        //   3) 都没有 -> 异步向模块进程（存档库）要，回来后重绘这一行
                        //      ⚠ 绝不能在这里同步查 provider：UI 线程跨进程调用会卡死。
                        String key = RecallOriginal.originalKeyOf(msg);
                        String orig = RecallOriginal.findOriginalOf(msg);
                        if (orig == null) {
                            // 内存与库里都还没有 -> 异步向模块进程（存档库）要，
                            // 回来后 applyRestored 会重绘这一行。
                            RecallOriginal.askArchive(param.thisObject, msg, key);
                            return;
                        }
                        param.setResult(((String) r) + "\n" + orig);
                        RecallOriginal.markRecalledRow(param.thisObject);
                    } catch (Throwable ignored) {
                    }
                }
            });
            XposedBridge.log(TAG + " ChatRowUndo.B2 hook installed");
            // 启动自检：验证「按 rowid-1 取被撤回原文」这条路在真机上成立。
            // 放到后台线程，别在安装 hook 的主线程上做磁盘 IO。
            try {
                new Thread(new Runnable() {
                    public void run() {
                        try {
                            Thread.sleep(2500L);
                            RecallOriginal.selfCheck();
                        } catch (Throwable ignored) {
                        }
                    }
                }).start();
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " ChatRowUndo.B2 hook fail: " + t);
        }

        // 原文在上、译文在下：原生 I2() 的逻辑是“有译文时主文本 = 译文、抽屉 = 原文”，
        // 用户要的是反过来。在 I2() 算完之后、z2() 建布局之前把 n7/w7 对调。
        // I2() 每次重算都从 N0()/B2() 读新值，对调幂等；f2() 调 I2() 在先、i2()/z2() 建布局在后，
        // 同一次绑定内一定赶得上。
        try {
            Class<?> clsChatRowHasCaption = Class.forName(
                    "com.zing.zalo.ui.chat.chatrow.ChatRowHasCaption", false, cl);
            // [ZALOCN] 撤回原文着色：i2() 之后 A7(StaticLayout)/E7(CharSequence) 才定稿，
            //   这时把原文那一段换成淡黄色 span，重建 StaticLayout。
            //   StaticLayout 绘制时 span 的 ForegroundColorSpan 优先于 paint 的颜色，
            //   所以「消息被撤回」保持原色、下面原文变淡黄。
            // 26.12.01 起 i2() 第二参数类型从 dx3 改为 sy3；两个都试。
            Class<?> clsDx3 = firstClass(cl, "dx3", "sy3");
            if (clsDx3 == null) {
                XposedBridge.log(TAG + " dx3/sy3 class not found, skip i2 colorize hook");
            }
            boolean i2Hooked = HookUtil.hookDeep(clsChatRowHasCaption, "i2",
                    new Class<?>[]{clsVv3, clsDx3, int.class},
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                // 撤回提示行：确保显示「消息被撤回 + 淡黄原文」
                                RecallOriginal.ensureRecallText(param.thisObject);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " ensureRecallText error: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG + " ChatRowHasCaption.i2 hook "
                    + (i2Hooked ? "installed" : "NOT installed"));
            HookUtil.hookDeep(clsChatRowHasCaption, "I2", new Class<?>[0],
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                // [ZALOCN] 撤回气泡下方显示原文：
                                //   I2() 跑完后 n7/w7/t7 才是最终值，这时填 w7 才不会被覆盖。
                                RecallOriginal.onRowBound(param.thisObject);
                                swapTranslationLayout(param.thisObject);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " swapTranslationLayout error: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG + " ChatRowHasCaption.I2 hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " ChatRowHasCaption hook fail: " + t);
        }
    }


    /**
     * 注册「撤回原文回填」的广播接收器（Zalo 进程侧）。
     *
     * 存档库在模块进程（com.zalocn），Zalo 进程读不到它的目录，
     * 所以撤回后原文要通过广播向模块进程要，拿到后填进行对象并重绑刷新。
     *
     * @param fallbackCtx HostContext 还没就绪时用行对象的 Context
     */
    private static void installRestoreReceiver(Context fallbackCtx) {
        try {
            if (restoreReceiverInstalled) {
                return;
            }
            // 【必须用 Application context 注册】
            //   用 Activity context（row.getContext()）注册的话，
            //   聊天页 Activity 重建/销毁后 receiver 就失效，
            //   模块回传的原文就再也收不到 —— 表现为「更新模块后内容不显示」。
            Context ctx = HostContext.get();
            if (ctx == null) {
                ctx = fallbackCtx == null ? null : fallbackCtx.getApplicationContext();
            }
            if (ctx == null) {
                pendingRestoreReceiver = true;   // 等下次有 Context 再来
                return;
            }
            ctx = ctx.getApplicationContext();
            android.content.IntentFilter f = new android.content.IntentFilter(
                    ArchiveReceiver.ACTION_RET_RESTORE);
            final android.content.BroadcastReceiver recv = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent in) {
                    try {
                        String key = in.getStringExtra("msgId");
                        String content = in.getStringExtra("content");
                        if (key == null || content == null || content.length() == 0) {
                            return;
                        }
                        RecallOriginal.applyRestored(key, content);
                    } catch (Throwable t) {
                        android.util.Log.w(TAG, "restore recv fail: " + t);
                    }
                }
            };
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(recv, f, android.content.Context.RECEIVER_EXPORTED);
            } else {
                ctx.registerReceiver(recv, f);
            }
            restoreReceiverInstalled = true;
            pendingRestoreReceiver = false;
            XposedBridge.log(TAG + " restore receiver registered");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " restore receiver fail: " + t);
        }
    }

    /** 按顺序尝试裸包名类名，返回第一个能加载的；全部失败返回 null。 */
    private static Class<?> firstClass(ClassLoader cl, String... names) {
        for (String n : names) {
            try {
                return Class.forName(n, false, cl);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * 译文对象 p7g 的构造函数在不同 Zalo 版本上参数会变（26.11.02 已不是
     * (String,String,boolean,HashMap)），按「参数个数 + 末位 HashMap」宽容匹配，
     * 拿不到就返回 null，功能降级但不会让整段 hook 失效。
     */
    private static Constructor<?> findTranslationCtor(Class<?> cls) {
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            Class<?>[] ps = c.getParameterTypes();
            if (ps.length == 4 && ps[0] == String.class && ps[1] == String.class
                    && ps[2] == boolean.class && HashMap.class.isAssignableFrom(ps[3])) {
                return c;
            }
        }
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            Class<?>[] ps = c.getParameterTypes();
            if (ps.length >= 2 && ps[0] == String.class && HashMap.class.isAssignableFrom(ps[ps.length - 1])) {
                return c;
            }
        }
        return null;
    }

    private static void onBeforeSetMessage(XC_MethodHook.MethodHookParam param) throws Exception {
        Object row = param.thisObject;
        Object vv3 = param.args[0];

        // [ZALOCN] 回填 receiver 延后注册（HostContext 可能还没就绪）
        try {
            if (pendingRestoreReceiver && row instanceof View) {
                installRestoreReceiver(((View) row).getContext());
            }
        } catch (Throwable ignored) {
        }

        // [ZALOCN] 消息存档：**必须放在类型过滤和翻译开关之前**。
        //   1) 存档独立于翻译功能 —— 翻译关着也要存；
        //   2) 要覆盖所有消息类型 —— 放在 isInstance 过滤后图片/文件就存不到了；
        //   3) 撤回时 Zalo 会清空 MsgContent（实测 MsgType 变 36、内容变空），
        //      重新渲染拿到的是空串，所以**只有第一次渲染时存得下**。
        archiveMessage(row, vv3);

        // [ZALOCN] 撤回气泡显示原文：必须在 ChatRowText 过滤之前。
        //   撤回气泡是 ChatRowUndo（不是 ChatRowText 的子类），
        //   放在过滤之后会整个漏掉 —— 这是之前注入一直空转的根因。
        //   这里维护 (会话, 会话内序号) -> 原文 的内存表：
        //   撤回消息 ry3.p==36 且 ry3.f==""，被撤回的原消息 ry3.e 比它小 1 且原文还在。
        try {
            RecallOriginal.onMessage(row, vv3);
        } catch (Throwable ignored) {
        }

        // v1 只做纯文本气泡（图片/文件等 caption 以后再说）。
        if (!clsChatRowText.isInstance(row)) {
            return;
        }
        if (vv3 == null) {
            return;
        }
        TranslateConfig cfg = TranslateConfig.loadForHookFresh();
        if (!cfg.enabled) {
            return;
        }
        // 接收翻译的目标语（面板全局设置，默认中文）。
        String target = cfg.incomingTargetLang != null && cfg.incomingTargetLang.length() > 0
                ? cfg.incomingTargetLang : "zh";
        // 已有译文（原生或已注入）——直接跳过，也是重绑定的天然防循环闸。
        if (hasValidTranslation(vv3, target)) {
            return;
        }
        String text = (String) getField(vv3, "f");
        // [ZALOCN] 撤回消息（实测 MsgType=36）的原文已被 Zalo 清空（f=""），
        //   撤回原文的显示由 RecallOriginal 处理（拼在气泡主文本里 + 淡黄着色），
        //   这里不参与翻译。
        if (text == null || text.trim().length() < 2) {
            return;
        }
        // 已是目标语言，不用翻。目标=中文时沿用现成的汉字启发式；
        // 其他目标语用 Zalo 自身的检测结果（vv3.z1()）。
        if ("zh".equals(target)) {
            if (containsHan(text)) {
                return;
            }
        } else if (target.equals(detectedLang(vv3))) {
            return;
        }
        Object msgId = getField(vv3, "b");
        if (msgId == null) {
            return;
        }
        String key = messageKey(msgId);
        if (key == null) {
            return;
        }
        String threadId = (String) getField(msgId, "c");
        if (origTexts.size() > 500) origTexts.clear();
        origTexts.put(key, text); origByVv3.put(vv3, text); // 记住纯原文
        recordRecent(threadId, key, text);
        // 记下这行所属 ChatView 对应的会话，供发送侧翻译取上下文
        if (threadId != null) {
            try {
                Object cv = findChatViewAncestor((View) row);
                if (cv != null) {
                    threadByChatView.put(cv, threadId);
                }
            } catch (Throwable ignored) {
            }
        }
        // 用户手动隐藏过译文的消息不再自动翻。
        TranslateStore st = storeFor(row);
        if (st != null && st.isHidden(key)) {
            return;
        }
        // 自己发的消息不做接收翻译（发送侧翻译走发送键拦截）。
        String sender = (String) getField(vv3, "c");
        // 记下行 -> 消息映射，供滚动停下后的补翻遍历用；同时给聊天列表挂
        // 滚动监听（找不到列表就降级回现有 setMessage 行为）。
        rowByView.put((View) row, new RowInfo(key, text, threadId, sender, vv3, msgId));
        ensureScrollListener((View) row);
        if (selfUid != null && selfUid.length() > 0 && selfUid.equals(sender)) {
            return;
        }
        // 缓存命中：before-hook 阶段注入，绑定布局直接按译文算。
        if (st != null) {
            String cached = st.getCached(text, "auto", target);
            if (cached != null) {
                injectTranslation(vv3, cached, detectedLang(vv3), target);
                return;
            }
        }
        if (!cfg.hasApi()) {
            return;
        }
        // 不再因滚动而推迟：新消息立即入队翻译，避免"要等"
        enqueueTranslation(row, vv3, msgId, key, text, threadId, detectedLang(vv3), -1, target, false);
    }

    // ============================================================
    // 1b. 滚动跟随翻译：停下再翻，只翻当前可见行
    // ============================================================

    /** 行 -> 消息映射条目（滚动停下后补翻时用）。 */
    private static class RowInfo {
        final String key;
        final String text;
        final String threadId;
        final String sender;
        final Object vv3;
        final Object msgId;

        RowInfo(String key, String text, String threadId, String sender, Object vv3, Object msgId) {
            this.key = key;
            this.text = text;
            this.threadId = threadId;
            this.sender = sender;
            this.vv3 = vv3;
            this.msgId = msgId;
        }
    }

    /**
     * 提交一条翻译请求（绑定路径与停下补翻路径共用）。
     * gen < 0 = 绑定路径，不做代号检查；gen >= 0 = 停下补翻路径，任务开始
     * 执行前核对代号，过期（用户又滑走了）直接丢弃，不调 API。
     * 返回 false = 在途已满或已在翻译，本次不发起（停下后自动补翻）。
     */
    private static boolean enqueueTranslation(final Object rowRef, final Object vv3Ref,
            final Object msgIdRef, final String keyRef, final String textRef,
            final String threadRef, final String detected, final long gen,
            final String targetLang, final boolean priority) {
        if (!priority && inFlight.size() >= MAX_IN_FLIGHT) {
            return false;
        }
        if (!inFlight.add(keyRef)) {
            return false;
        }
        // 手动点击不带上下文（更快、token 更少），自动翻译保留上下文
        final String context = priority ? null : recentContext(threadRef, textRef);
        ExecutorService pool = priority ? MANUAL_POOL : TRANSLATE_POOL;
        pool.execute(new Runnable() {
            @Override
            public void run() {
                if (gen >= 0 && gen != scrollGeneration.get()) {
                    inFlight.remove(keyRef); // 过期任务直接丢弃，不调 API
                    return;
                }
                TranslateConfig c2 = TranslateConfig.loadForHookFresh();
                // 用 Zalo 检测到的真实源语言；取不到才用 auto。
                // 只有当源语言与目标语言相同（不该翻）时用 auto 让模型自行判断。
                String from = (detected != null && detected.length() > 0) ? detected : "auto";
                if (from.equalsIgnoreCase(targetLang)) from = "auto";
                String translated = TransRouter.translate(c2, textRef, from, targetLang, context);
                if (translated != null && store != null) {
                    store.putCached(textRef, "auto", targetLang, translated);
                }
                final String result = translated;
                mainHandler().post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            applyTranslation(rowRef, vv3Ref, msgIdRef, result, targetLang);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + " applyTranslation error: " + t);
                        } finally {
                            inFlight.remove(keyRef);
                            // 翻完一条腾出在途名额：若停下时因满员漏翻了可见行，
                            // 再扫一遍补上。只在成功且缓存可用时触发——失败
                            // 的行不等（避免失败重试死循环），下次停下再试。
                            if (result != null) {
                                failRetries.remove(keyRef);
                            }
                            if (result != null && store != null) {
                                scheduleIdleRescan();
                            } else if (result == null) {
                                // API 偶尔超时/失败：清掉缓存标记并延时重试一次，
                                // 避免这条消息永久停在原文
                                inFlight.remove(keyRef);
                                Integer tries = failRetries.get(keyRef);
                                int n = tries == null ? 0 : tries;
                                if (failRetries.size() > 200) failRetries.clear(); // 防止长期累积
                                if (n < 2) {
                                    failRetries.put(keyRef, n + 1);
                                    if (store != null) store.removeCached(textRef, "auto", targetLang);
                                    mainHandler().postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            try {
                                                // 直接对这条消息重新入队，不依赖补扫/行缓存
                                                inFlight.remove(keyRef);
                                                enqueueTranslation(rowRef, vv3Ref, msgIdRef, keyRef,
                                                        textRef, threadRef, detected, -1L, targetLang, false);
                                            } catch (Throwable ignored) {
                                            }
                                        }
                                    }, 1200);
                                } else {
                                    failRetries.remove(keyRef);
                                }
                            }
                        }
                    }
                });
            }
        });
        return true;
    }

    /** 滚动停下后防抖约 300ms，再扫一遍当前可见行（代号 +1，旧任务作废）。 */
    private static void scheduleIdlePass(final Object rv) {
        try {
            final long gen = scrollGeneration.incrementAndGet();
            if (pendingIdleRun != null) {
                mainHandler().removeCallbacks(pendingIdleRun);
            }
            Runnable r = new Runnable() {
                @Override
                public void run() {
                    runIdlePass(rv, gen);
                }
            };
            pendingIdleRun = r;
            mainHandler().postDelayed(r, 300);
        } catch (Throwable t) {
            XposedBridge.log(TAG + " scheduleIdlePass fail: " + t);
        }
    }

    /** 翻完一条后补扫（只在未滚动、列表已知时）。 */
    private static void scheduleIdleRescan() {
        try {
            if (listScrolling) return;
            final Object rv = lastRvRef == null ? null : lastRvRef.get();
            if (rv == null) return;
            // 不递增 scrollGeneration：否则会把正在飞行的 gen>=0 任务全判过期丢弃。
            // 直接在当前代号下再扫一遍当前可见行即可。
            mainHandler().postDelayed(new Runnable() {
                @Override
                public void run() {
                    try { runIdlePass(rv, -1L); } catch (Throwable ignored) {}
                }
            }, 200);
        } catch (Throwable ignored) {
        }
    }

    /** 停下补翻：遍历当前可见子 View（预加载的屏幕外一两行也算可见），
     *  没有译文、没有缓存的行发请求；滑动过程中只读缓存。 */
    /** 从可见行 View 直接提取消息信息（onBeforeSetMessage 没跑过时用）。 */
    private static RowInfo infoFromView(View child) {
        try {
            Object vv3 = callMethod(child, "getMessage");
            if (vv3 == null) return null;
            String text = (String) getField(vv3, "f");
            if (text == null || text.trim().length() < 2) return null;
            Object msgId = getField(vv3, "b");
            if (msgId == null) return null;
            String key = messageKey(msgId);
            if (key == null) return null;
            String threadId = (String) getField(msgId, "c");
            // 发送者 = ry3.c。
            //   MessageId.c 是**会话对方** uid（= threadId，所有消息都一样）；
            //   MessageId.d 才是消息 id 里的另一方；
            //   真正的「谁发的」是 ry3.c（存档里 senderName 与它一致）。
            String sender = (String) getField(vv3, "c");
            if (origTexts.size() > 500) origTexts.clear();
        origTexts.put(key, text); origByVv3.put(vv3, text); // 记住纯原文
            return new RowInfo(key, text, threadId, sender, vv3, msgId);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void runIdlePass(Object rv, long gen) {
        try {
            if (rv == null || !(rv instanceof ViewGroup)) {
                return;
            }
            if (gen != scrollGeneration.get()) {
                return; // 已被更新的停下取代
            }
            TranslateConfig cfg = TranslateConfig.loadForHookFresh();
            if (!cfg.enabled) {
                return;
            }
            if (!cfg.hasApi()) {
                return;
            }
            // 接收翻译的目标语（面板全局设置，默认中文）。
            final String target = cfg.incomingTargetLang != null && cfg.incomingTargetLang.length() > 0
                    ? cfg.incomingTargetLang : "zh";
            TranslateStore st = storeFor(rv);
            ViewGroup vg = (ViewGroup) rv;
            int n = vg.getChildCount();
            for (int i = 0; i < n; i++) {
                try {
                    View child = vg.getChildAt(i);
                    if (child == null) {
                        continue;
                    }
                    RowInfo info = rowByView.get(child);
                    if (info == null) {
                        info = infoFromView(child);
                        if (info != null) rowByView.put(child, info);
                    }
                    if (info == null || info.vv3 == null || info.text == null) {
                        continue;
                    }
                    if (hasValidTranslation(info.vv3, target)) {
                        continue;
                    }
                    // 已是目标语言，不用翻（目标=中文时沿用汉字启发式，
                    // 其他目标语用 Zalo 自身的检测结果）。
                    if ("zh".equals(target)) {
                        if (containsHan(info.text)) {
                            continue;
                        }
                    } else if (target.equals(detectedLang(info.vv3))) {
                        continue;
                    }
                    if (st != null && st.isHidden(info.key)) {
                        continue;
                    }
                    if (selfUid != null && selfUid.length() > 0 && selfUid.equals(info.sender)) {
                        continue;
                    }
                    if (st != null) {
                        String cached = st.getCached(info.text, "auto", target);
                        if (cached != null) {
                            // 缓存命中立刻显示（走与异步回包同一校验+重绑定）。
                            try {
                                applyTranslation(child, info.vv3, info.msgId, cached, target);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " idle cache apply fail: " + t);
                            }
                            continue;
                        }
                    }
                    enqueueTranslation(child, info.vv3, info.msgId, info.key,
                            info.text, info.threadId, detectedLang(info.vv3), gen, target, false);
                } catch (Throwable t) {
                    XposedBridge.log(TAG + " idle row fail: " + t);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " runIdlePass fail: " + t);
        }
    }

    /** 滚动状态变化：停下（IDLE=0）时安排补翻；否则只记“在滚动”。 */
    private static void onListScrollStateChanged(Object rv, int newState) {
        try {
            lastRvRef = new WeakReference<Object>(rv);
            if (newState == 0) { // SCROLL_STATE_IDLE
                listScrolling = false;
                scheduleIdlePass(rv);
            } else {
                listScrolling = true;
                lastScrollMoveAt = System.currentTimeMillis();
                if (pendingIdleRun != null) {
                    mainHandler().removeCallbacks(pendingIdleRun);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " scroll state fail: " + t);
        }
    }

    /** 正在滚动：只记状态，并取消待执行的补翻（停下后重新安排）。 */
    private static void onListScrolled() {
        listScrolling = true;
        lastScrollMoveAt = System.currentTimeMillis();
        try {
            if (pendingIdleRun != null) {
                mainHandler().removeCallbacks(pendingIdleRun);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 给行所在的聊天列表挂一次滚动监听（找不到就静默降级）。 */
    /** 是否在“真正在滚动”的窗口内；超时强制当 idle，防止自动翻译永久停摆。 */
    private static boolean isScrollingNow() {
        if (!listScrolling || lastScrollMoveAt <= 0L) return false;
        return (System.currentTimeMillis() - lastScrollMoveAt) < SCROLL_IDLE_TIMEOUT_MS;
    }

    /** 定时补扫：不依赖 OnScrollListener，列表还活着就持续补翻可见未翻行。 */
    private static void startPeriodicScan() {
        try {
            mainHandler().postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        Object rv = lastRvRef == null ? null : lastRvRef.get();
                        if (rv != null && !isScrollingNow()) {
                            TranslateConfig cfg = TranslateConfig.loadForHookFresh();
                            if (cfg != null && cfg.enabled && cfg.hasApi()) {
                                runIdlePass(rv, -1L); // -1 跳过代号检查
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    startPeriodicScan(); // 常驻
                }
            }, PERIODIC_SCAN_MS);
        } catch (Throwable ignored) {
        }
    }

    private static void ensureScrollListener(View row) {
        try {
            if (clsOnScrollListener == null && !scrollListenerTried) {
                scrollListenerTried = true;
                try {
                    clsOnScrollListener = Class.forName(
                            "androidx.recyclerview.widget.RecyclerView$OnScrollListener",
                            false, zaloCl);
                } catch (Throwable t) {
                    XposedBridge.log(TAG + " OnScrollListener not found, idle-scroll disabled: " + t);
                }
            }
            Object rv = findRecyclerViewAncestor(row);
            if (rv == null) {
                return;
            }
            // 无论监听器是否可用都记下列表：定时补扫靠它工作
            lastRvRef = new WeakReference<Object>(rv);
            if (clsOnScrollListener == null) {
                return; // 无监听器时由 startPeriodicScan 兜底
            }
            if (scrollListenersDone.containsKey(rv)) {
                return;
            }
            scrollListenersDone.put(rv, Boolean.TRUE);
            Object listener = Proxy.newProxyInstance(zaloCl,
                    new Class<?>[]{clsOnScrollListener},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            try {
                                String name = method.getName();
                                if ("onScrollStateChanged".equals(name)
                                        && args != null && args.length == 2) {
                                    onListScrollStateChanged(args[0],
                                            ((Integer) args[1]).intValue());
                                } else if ("onScrolled".equals(name)) {
                                    onListScrolled();
                                } else if ("hashCode".equals(name)) {
                                    return Integer.valueOf(System.identityHashCode(proxy));
                                } else if ("equals".equals(name)) {
                                    return Boolean.valueOf(proxy == args[0]);
                                } else if ("toString".equals(name)) {
                                    return "ZaloZhScrollListener";
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " scroll listener fail: " + t);
                            }
                            return null;
                        }
                    });
            callMethod(rv, "addOnScrollListener", listener);
            XposedBridge.log(TAG + " scroll listener attached to chat list");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " ensureScrollListener fail: " + t);
        }
    }

    /** 沿父链找 RecyclerView（按类名逐级比对，子类也认；找不到返回 null）。 */
    private static Object findRecyclerViewAncestor(View v) {
        try {
            View p = v;
            for (int i = 0; i < 12 && p != null; i++) {
                if (isRecyclerView(p)) {
                    return p;
                }
                Object parent = p.getParent();
                p = parent instanceof View ? (View) parent : null;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isRecyclerView(View v) {
        try {
            Class<?> c = v.getClass();
            while (c != null) {
                if ("androidx.recyclerview.widget.RecyclerView".equals(c.getName())) {
                    return true;
                }
                c = c.getSuperclass();
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 异步回包应用：先核对行当前消息仍是目标消息（防 RecyclerView 复用串位）。 */
    private static void applyTranslation(Object row, Object vv3, Object msgId, String translated,
            String targetLang) throws Exception {
        if (row == null || translated == null) {
            return;
        }
        Object cur = callMethod(row, "getMessage");
        Object curId = (cur == null) ? null : callMethod(cur, "getItemId");
        if (cur == null || curId == null || !curId.equals(msgId)) {
            // 行已被复用：仍把译文写进这条消息对象，滚回来重绑即可看到
            try {
                boolean forcedRow = forceRefresh.remove(vv3) != null;
                if (hasTranslation(vv3) && !forcedRow) return;
                injectTranslation(vv3, translated, detectedLang(vv3), targetLang);
            } catch (Throwable ignored) {}
            return;
        }
        // 原生翻译已存在就丢弃自己的注入；但点消息强制重翻时允许覆盖
        boolean forced = forceRefresh.remove(vv3) != null;
        if (hasTranslation(vv3) && !forced) {
            return;
        }
        injectTranslation(vv3, translated, detectedLang(vv3), targetLang);
        // 走一次完整重绑定，让 I2()/z2() 按新 o3 重算 n7/w7/e8。
        callMethod(row, "setMessage", vv3);
    }

    /**
     * 原文在上、译文在下：I2() 算完后 n7 = 译文（主文本）、w7 = 原文（进抽屉），
     * 这里对调成 n7 = 原文、w7 = 译文。x7 是按原文算出的 span 段落，套到译文上会错位，
     * 抽屉缓存 s7/r7 是按旧 w7 建的，都清掉让抽屉按译文重建。q7 保持为译文
     * （ChatRowHasCaption.L() 靠它判断译文是否变了）；o7 不变（n7 仍非空）。
     * 无译文时 u7 为 false，直接返回；“隐藏译文”（o3.c=false）时 N0() 为 null，
     * I2() 走无译文分支，同样不动，只显示原文。
     */
    private static void swapTranslationLayout(Object row) throws Exception {
        if (row == null) {
            return;
        }
        Boolean u7 = (Boolean) getField(row, "u7");
        if (u7 == null || !u7.booleanValue()) {
            return;
        }
        String n7 = (String) getField(row, "n7"); // 译文
        String w7 = (String) getField(row, "w7"); // 原文
        if (n7 == null || w7 == null) {
            return;
        }
        // [ZALOCN] 撤回气泡不做对调：
        //   撤回行的 n7 = 「消息被撤回」（主文本）、w7 = 被撤回的原文（抽屉）。
        //   用户要的就是「主行=撤回提示，下面另起一行=原文」，
        //   对调会把原文顶到主行、撤回提示塞进抽屉，正好反了。
        if (RecallOriginal.isRecallRow(row)) {
            return;
        }
        setField(row, "n7", w7);
        setField(row, "w7", n7);
        setField(row, "x7", null);
        setField(row, "s7", null);
        setField(row, "r7", null);
    }

    /** 注入译文：26.12.01 走「f = 原文\n译文」气泡内双行（injectedFallback），旧版走 vv3.o3=p7g/mdg。 */
    private static void injectTranslation(Object vv3, String translated, String detected,
            String targetLang) throws Exception {
        String from = (detected == null || detected.length() == 0) ? "vi" : detected;
        // 26.12.01：Zalo 的原生翻译渲染（gl4 抽屉）带「由 Zalo AI 翻译 · 更改语言」标签，
        // 会破坏「原文在上、译文在下、无标签」的效果。所以 26.12.01 不再注入 n3/o3 触发
        // 原生翻译，而是直接把译文拼进 f 字段，气泡自绘 StaticLayout 天然渲染成两行纯文本。
        // 判断「是否 26.12.01」以 gmg/bmg 类是否存在为准（26.11.x 没有这两个类）。
        if (clsGmg != null || clsBmg != null) {
            String orig = origByVv3.get(vv3);
            if (orig == null) {
                String cur = (String) getField(vv3, "f");
                orig = (cur == null) ? "" : (injectedFallback.containsKey(vv3)
                        && cur.indexOf('\n') > 0 ? cur.substring(0, cur.indexOf('\n')) : cur);
                origByVv3.put(vv3, orig);
            }
            String shown = (orig.length() == 0) ? translated : orig + "\n" + translated;
            setField(vv3, "f", shown);
            injectedFallback.put(vv3, Boolean.TRUE);
            return;
        }
        // 旧版原生译文槽：译文显示在独立的一行（气泡下方），原文保持不变。
        // mdg 结构(逆向确认)：mdg.a=源语言, b=目标语言码, c=显示开关, d=HashMap<语言码,ldg>；
        // mdg.a() 返回 ((ldg)d.get(b)).a，Zalo 据此把译文放到独立译文行。
        if (ctorP7g != null && ctorO7g != null) {
            HashMap<String, Object> map = new HashMap<String, Object>();
            map.put(targetLang, ctorO7g.newInstance(translated, ""));
            Object slot = ctorP7g.newInstance(from, targetLang, Boolean.TRUE, map);
            setField(vv3, "o3", slot);
            return;
        }
        // 原生槽不可用才降级：f = 原文+"\n"+译文（同一框显示）
        String orig2 = origByVv3.get(vv3);
        if (orig2 == null) {
            String cur2 = (String) getField(vv3, "f");
            orig2 = (cur2 == null) ? "" : (injectedFallback.containsKey(vv3)
                    && cur2.indexOf('\n') > 0 ? cur2.substring(0, cur2.indexOf('\n')) : cur2);
            origByVv3.put(vv3, orig2);
        }
        String shown2 = (orig2.length() == 0) ? translated : orig2 + "\n" + translated;
        setField(vv3, "f", shown2);
        injectedFallback.put(vv3, Boolean.TRUE);
    }

    private static boolean hasTranslation(Object vv3) {
        if (vv3 == null) {
            return false;
        }
        if (injectedFallback.containsKey(vv3)) {
            return true;
        }
        // 26.12.01 走 h04.n3 注入：n3 非空且能取出非空译文即算已翻。
        try {
            Object n3 = getField(vv3, "n3");
            if (n3 != null) {
                Object a = callMethod(n3, "a");
                if (a instanceof String && ((String) a).length() > 0) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Object r = callMethod(vv3, "K3");
            if (r instanceof Boolean && ((Boolean) r).booleanValue()) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        // 新版 K3 是字段而不是方法
        try {
            Object f = getField(vv3, "K3");
            if (f instanceof Boolean && ((Boolean) f).booleanValue()) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            return getField(vv3, "o3") != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 严格判断译文是否有效：o3 存在还不够，目标语言的译文必须含汉字。
     * 防止 Zalo 原生越南语译文或历史错误注入被误当作已翻译。
     */
    /**
     * 译文是否有效：与具体语言无关，只要有非空译文即可。
     * 不能用 containsHan 判断——目标语言可能是英语/日语/韩语等不含汉字的语言。
     */
    private static boolean hasValidTranslation(Object vv3, String targetLang) {
        if (vv3 == null) return false;
        if (injectedFallback.containsKey(vv3)) return true; // 我们自己的兜底注入可信
        // 26.12.01：译文在 h04.n3（gmg），读 n3.a() 非空即有效。
        try {
            Object n3 = getField(vv3, "n3");
            if (n3 != null) {
                Object a = callMethod(n3, "a");
                if (a instanceof String) {
                    return ((String) a).trim().length() > 0;
                }
                return false;
            }
        } catch (Throwable ignored) {
        }
        Object o3 = null;
        try { o3 = getField(vv3, "o3"); } catch (Throwable ignored) {}
        if (o3 == null) return false;
        // o3 存在即视为已有译文（原生翻译槽）；内容解析仅用于日志，不作为有效性门槛。
        // 只有当明确读到空译文时才判无效。
        try {
            Object d = getField(o3, "d");
            if (d instanceof java.util.Map && !((java.util.Map) d).isEmpty()) {
                Object val = ((java.util.Map) d).get(targetLang);
                if (val == null) {
                    // 目标语言键没找到，但槽里有其它译文——取任意值
                    for (Object v : ((java.util.Map) d).values()) { val = v; break; }
                }
                if (val != null) {
                    Object txt = getField(val, "a");
                    if (txt instanceof String) return ((String) txt).trim().length() > 0;
                    Object txt2 = getField(val, "b");
                    if (txt2 instanceof String) return ((String) txt2).trim().length() > 0;
                }
            }
        } catch (Throwable ignored) {
        }
        // 读不到内部结构就保守认为已翻，避免重复翻译风暴
        return true;
    }

    private static String detectedLang(Object vv3) {
        try {
            Object r = callMethod(vv3, "z1");
            if (r instanceof String && ((String) r).length() > 0) {
                return (String) r;
            }
        } catch (Throwable ignored) {
        }
        try {
            Object f = getField(vv3, "z1");
            if (f instanceof String && ((String) f).length() > 0) {
                return (String) f;
            }
        } catch (Throwable ignored) {
        }
        return "vi";
    }

    // ============================================================
    // 撤回后回填原文：让 Zalo 界面仍显示原消息
    // ============================================================

    /**
     * 消息被撤回后（Zalo 清空了 MsgContent），用渲染时缓存的原文补回去。
     *
     * 【为什么用缓存而不是查存档库】
     *   存档库在模块进程，跨进程同步读会阻塞 UI 线程 ——
     *   上次 Zalo 连续 5 次 ANR 就是这么来的。
     *   而 origTexts 是**渲染时就放进来的进程内缓存**（key -> 原文），
     *   撤回通常发生在消息到达后不久，缓存里必然有，零跨进程调用。
     *
     * 【防循环】
     *   塞回原文后，下一次渲染 text 就非空了，不会再进这个分支。
     *   如果 Zalo 反复清空（每次渲染都从库里读空），会反复补 —— 这是期望行为，
     *   开销只是一次 Map 查找 + 反射，可忽略。
     *
     * 【受开关控制】
     *   设置页「撤回信息抓取」关掉时，这里也不补（保持 Zalo 原样）。
     */
    /**
     * 把撤回消息的原文注入到「译文行」（气泡下方），让界面上能看到原消息。
     *
     * 【为什么不直接改主行】
     *   主行显示「消息被撤回」是 Zalo 按撤回状态渲染的，而这个状态
     *   不在 vv3 的数值字段里（遍历过全部字段，没有 36 那个值），
     *   改内容字段不生效 —— 实测塞回原文后界面纹丝不动。
     *
     * 【为什么用译文槽】
     *   injectTranslation 走的是原生译文槽 vv3.o3（p7g 结构，逆向确认过），
     *   Zalo 会把译文放到气泡下方的独立一行，**不碰主行的撤回状态**。
     *   翻译功能一直在用这条路径，稳定可靠。
     *
     * 效果：
     *     ┌──────────────────┐
     *     │   消息被撤回      │   ← 主行，Zalo 原样
     *     │   原文内容…       │   ← 我们注入的译文行
     *     └──────────────────┘
     */
    private static void injectRecalledLine(Object row, Object vv3, String orig) {
        try {
            if (vv3 == null || orig == null || orig.trim().length() == 0) {
                return;
            }
            // 已经注入过就别再来（否则每次渲染都注入 + 重渲染 → 循环）
            if (hasTranslation(vv3)) {
                return;
            }
            TranslateConfig cfg = TranslateConfig.loadForHookFresh();
            String target = (cfg != null && cfg.incomingTargetLang != null
                    && cfg.incomingTargetLang.length() > 0)
                    ? cfg.incomingTargetLang : "zh";
            // 源语言只用于 Zalo 的槽位元数据：按内容猜，猜不出就当越南语
            String from = containsHan(orig) ? "zh" : "vi";
            injectTranslation(vv3, orig, from, target);
            // 【必须重新渲染】注入只是改了数据，界面不会自己刷新。
            //   实测：注入日志有了、界面纹丝不动，就是少了这一步。
            if (row != null) {
                callMethod(row, "setMessage", vv3);
            }
            android.util.Log.i("ZALO-ZH", "inject recalled line: target=" + target
                    + " len=" + orig.length());
        } catch (Throwable t) {
            // 注入失败就维持原样，存档里还有原文
            android.util.Log.w("ZALO-ZH", "inject recalled fail: " + t);
        }
    }


    /** 是否数值类型（反射取值要用 Number 统一处理）。 */
    private static boolean isNumeric(Class<?> c) {
        return c == int.class || c == Integer.class
                || c == long.class || c == Long.class
                || c == byte.class || c == Byte.class
                || c == short.class || c == Short.class;
    }

    /** 把 long 值塞回对应类型的字段（字段可能是 int/long/byte/short）。 */
    private static Object coerce(Class<?> c, long v) {
        if (c == int.class || c == Integer.class) return Integer.valueOf((int) v);
        if (c == long.class || c == Long.class) return Long.valueOf(v);
        if (c == byte.class || c == Byte.class) return Byte.valueOf((byte) v);
        if (c == short.class || c == Short.class) return Short.valueOf((short) v);
        return Integer.valueOf((int) v);
    }

    /**
     * 把内存消息对象里的「撤回类型」降级成普通消息。
     *
     * 【为什么必须做】
     *   实测：撤回后 Zalo 显示「消息被撤回」是**按 MsgType=36（0x24）**判断的，
     *   不是看内容字段。只把内容塞回去、界面纹丝不动（回填日志有、界面没变）。
     *   把 type 改成 0 后，Zalo 按普通消息渲染，才能看到原文。
     *
     * 【怎么找到 type 字段】
     *   vv3 是混淆对象，字段名不可靠（内容是 "f"、消息 id 是 "b"）。
     *   这里遍历所有 int 字段，找值等于 36 的那个 —— 36 = 0x24 是撤回类型，
     *   在同一条消息对象里不会与其他字段撞值，误伤概率极低。
     *
     * 【只改内存，不碰数据库】
     *   Zalo 的撤回状态同步、本地库都不动，只影响这一次的界面渲染。
     *   下次从库里重新加载时仍是撤回状态 —— 但那时我们又会重新回填。
     */
    private static void demoteRecallType(Object vv3) {
        try {
            Field[] fs = vv3.getClass().getDeclaredFields();
            StringBuilder dump = new StringBuilder();
            int hits = 0;
            for (int i = 0; i < fs.length; i++) {
                Field f = fs[i];
                Class<?> ct = f.getType();
                // 只处理数值类型（int/Integer/long/Long/byte/Byte/short/Short）
                if (!isNumeric(ct)) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object v = f.get(vv3);
                    if (v == null) {
                        continue;
                    }
                    long lv = ((Number) v).longValue();
                    // 诊断：把所有数值字段打出来，便于确认 type 到底是哪个、值多少
                    if (dump.length() < 300) {
                        dump.append(f.getName()).append('=').append(lv).append(' ');
                    }
                    if (lv == 36) {                        // 0x24 = 撤回
                        f.set(vv3, coerce(ct, 0));         // 降级为普通消息
                        hits++;
                        android.util.Log.i("ZALO-ZH",
                                "demote recall type: field=" + f.getName() + " 36->0");
                    }
                } catch (Throwable ignored) {
                }
            }
            if (hits == 0) {
                // 没找到 36：把数值字段打出来，便于定位 type 到底叫什么、值多少
                android.util.Log.i("ZALO-ZH", "demote: no field==36; numeric={"
                        + dump + "}");
            }
        } catch (Throwable t) {
            // 降不了就维持原样，至少存档里还有原文
        }
    }

    /**
     * 是否疑似「撤回占位文字」。
     *
     * Zalo 撤回后渲染的文案随语言变（中文「消息已撤回」、越南语「đã thu hồi」、
     * 英文 recalled/unsend 等）。用关键词匹配，宁可多判：
     *   误判的代价只是去 Map 里取一次原文再塞回去（塞的是同一条，无变化），
     *   漏判的代价是撤回后看不到原文。
     */
    private static boolean looksLikeRecallPlaceholder(String t) {
        if (t == null) {
            return false;
        }
        String s = t.trim().toLowerCase();
        if (s.length() == 0 || s.length() > 60) {
            return false;      // 真实消息一般更长，不猜
        }
        return s.contains("撤回") || s.contains("已撤")
                || s.contains("thu hồi") || s.contains("recall")
                || s.contains("unsend") || s.contains("đã xóa");
    }





    /**
     * 会话显示名解析：把 uid（如 466647090）换成 Zalo 自己显示的名字（如「小号」）。
     *
     * 数据源是 Zalo 的全局库 zalo_x_1.db 的 new_messages_2 表
     * （uid -> displayName），渲染 hook 跑在 Zalo 进程里，读自己的库有权限。
     *
     * 【为什么要缓存】
     *   渲染 hook 在 UI 线程，每次查库会卡。同一会话只在**首次**查一次，
     *   之后走进程内 Map。SQLite 单行查询约 1ms，首次可接受。
     *
     * 【拿不到怎么办】
     *   返回 null，存档里就存 uid 原样 —— 不编造名字。
     */
    private static final java.util.Map<String, String> THREAD_NAME_CACHE =
            new java.util.HashMap<String, String>();

    private static String resolveThreadName(Context ctx, String threadId) {
        if (threadId == null || threadId.length() == 0) {
            return null;
        }
        synchronized (THREAD_NAME_CACHE) {
            String hit = THREAD_NAME_CACHE.get(threadId);
            if (hit != null) {
                return hit.length() == 0 ? null : hit;   // 空串表示"查过但没有"
            }
        }
        String name = "";
        android.database.sqlite.SQLiteDatabase db = null;
        android.database.Cursor cur = null;
        try {
            String path = "/data/data/com.zing.zalo/databases/zalo_x_1.db";
            db = android.database.sqlite.SQLiteDatabase.openDatabase(
                    path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
            cur = db.rawQuery("SELECT displayName FROM new_messages_2 WHERE uid = ?",
                    new String[]{threadId});
            if (cur != null && cur.moveToFirst()) {
                String v = cur.getString(0);
                if (v != null && v.trim().length() > 0) {
                    name = v.trim();
                }
            }
        } catch (Throwable t) {
            // 读不到就存 uid，不编造
        } finally {
            if (cur != null) {
                try {
                    cur.close();
                } catch (Throwable ignored) {
                }
            }
            if (db != null) {
                try {
                    db.close();
                } catch (Throwable ignored) {
                }
            }
        }
        synchronized (THREAD_NAME_CACHE) {
            if (THREAD_NAME_CACHE.size() > 200) {
                THREAD_NAME_CACHE.clear();
            }
            THREAD_NAME_CACHE.put(threadId, name);
        }
        return name.length() == 0 ? null : name;
    }

    // ============================================================
    // 消息存档：对方撤回后本地仍能看到原文
    // ============================================================

    /**
     * 把消息原文交给模块进程落盘（非阻塞，失败静默，绝不影响渲染）。
     *
     * 【为什么必须在这里存】
     *   实测 Zalo 撤回时**直接清空原文**：
     *     撤回前 MsgStatus=3    MsgType=0   MsgContent='原文...'
     *     撤回后 MsgStatus=-128 MsgType=36 MsgContent=''
     *   事后从 Zalo 库里捞不回来，只能在第一次渲染时抢存。
     *
     * 【为什么走广播】
     *   hook 跑在 Zalo 进程，存档库在模块私有目录 /data/data/com.zalocn/，
     *   权限隔离写不进去（Zalo 也只有 READ_MEDIA_* 权限，写不了 sdcard）。
     *   显式组件的广播不受包可见性限制 —— 与配置读取同一条已验证的路径。
     *   ⚠ 用 sendBroadcast（异步），绝不能用有序广播 + wait：
     *     上次 Zalo 连续 5 次 ANR 就是那样造成的。
     */
    private static void archiveMessage(Object row, Object vv3) {
        try {
            if (vv3 == null) {
                return;
            }
            String text = (String) getField(vv3, "f");
            if (text == null || text.trim().length() == 0) {
                return;     // 撤回后重新渲染是空串，没有存的价值
            }
            // 撤回消息本身不存档：它的内容是「消息被撤回」这类提示，
            // 存进去会污染存档、还会让存档的序号和撤回行对不上。
            if (RecallOriginal.isRecalledMessage(vv3)) {
                return;
            }
            Object msgId = getField(vv3, "b");
            if (msgId == null) {
                return;
            }
            String key = messageKey(msgId);
            if (key == null || key.length() == 0) {
                return;
            }
            String threadId = (String) getField(msgId, "c");
            String sender = (String) getField(vv3, "c");

            Context ctx = null;
            if (row instanceof View) {
                try {
                    ctx = ((View) row).getContext();
                } catch (Throwable ignored) {
                }
            }
            if (ctx == null) {
                ctx = HostContext.get();
            }
            if (ctx == null) {
                return;
            }

            // 会话名：uid -> Zalo 自己显示的名字（查不到就存 uid 原样）
            String threadName = resolveThreadName(ctx, threadId);

            android.content.Intent i = new android.content.Intent(
                    ArchiveReceiver.ACTION_ARCHIVE_MSG);
            i.setClassName("com.zalocn", "com.zalocn.ArchiveReceiver");
            i.putExtra("threadId", threadId == null ? "" : threadId);
            i.putExtra("threadName", threadName == null ? "" : threadName);
            i.putExtra("sender", sender == null ? "" : sender);
            i.putExtra("msgId", key);
            i.putExtra("content", text);
            i.putExtra("timestamp", System.currentTimeMillis());
            // 会话内序号：撤回消息靠它找被撤回的那条（不依赖渲染顺序）
            i.putExtra("seq", RecallOriginal.seqOf(vv3));
            // 消息唯一 id：撤回后 Zalo 会清空原文，靠它精确回查存档里的原文
            i.putExtra("cliMsgId", RecallOriginal.cliMsgIdOf(vv3));
            ctx.sendBroadcast(i);
        } catch (Throwable t) {
            // 存档失败绝不能影响消息渲染
        }
    }

    private static String messageKey(Object msgId) {
        try {
            Object r = callMethod(msgId, "f1");
            if (r instanceof String && ((String) r).length() > 0) {
                return (String) r;
            }
        } catch (Throwable ignored) {
        }
        try {
            String a = (String) getField(msgId, "a");
            String c = (String) getField(msgId, "c");
            if (a != null && c != null) {
                return c + "|" + a;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ============================================================
    // 2. 长按菜单：显示原文/显示译文
    // ============================================================

    private static void installMenuHook(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        final ClassLoader cl = lpparam.classLoader;
        clsMenuView = Class.forName("com.zing.zalo.ui.chat.contextmenu.MessageContextMenuView", false, cl);
        // 菜单项工厂：旧版 u56.b，新版 zag.a / lnh.a（签名相同）；26.12.01 起菜单项
        // 改为 hb6(int id, String label, int icon)，不再走工厂。
        String[] factories = {"u56", "zag", "lnh"};
        String[] names = {"b", "a"};
        for (String cn : factories) {
            clsU56 = firstClass(cl, cn);
            if (clsU56 == null) {
                continue;
            }
            for (String mn : names) {
                try {
                    mU56b = clsU56.getMethod(mn, int.class, int.class, int.class, CharSequence.class);
                    break;
                } catch (Throwable ignored) {
                }
            }
            if (mU56b != null) {
                XposedBridge.log(TAG + " menu factory: " + cn + "." + mU56b.getName()
                        + " static=" + java.lang.reflect.Modifier.isStatic(mU56b.getModifiers()));
                break;
            }
        }
        if (mU56b == null) {
            XposedBridge.log(TAG + " menu factory not found, will try hb6 ctor on 26.12.01");
        }
        // 图标/颜色字段在新版改名或移除，取不到就用 0（菜单仍可显示文字）。
        // 26.12.01 图标资源类从 lkk 改为 f0l。
        iconTranslate = staticInt("f0l", "zds_ic_translator_line_32", 0);
        if (iconTranslate == 0) {
            iconTranslate = staticInt("lkk", "zds_ic_translator_line_32", 0);
        }
        colorB60 = staticInt("oik", "b60", 0);

        // 渲染前追加自定义项。26.12.01 起渲染方法从 G6() 改为 H6()（无参，X1 已填好原生项），
        // 旧版是 G6()。两个都试，hook 到哪个用哪个。
        boolean renderHooked = HookUtil.hookDeep(clsMenuView, "H6", new Class<?>[0],
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            onBeforeMenuRender(param);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + " onBeforeMenuRender error: " + t);
                        }
                    }
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            wireRetranslateClick(param.thisObject);
                        } catch (Throwable t) {
                        }
                    }
                });
        XposedBridge.log(TAG + " menu H6 hook " + (renderHooked ? "installed" : "NOT installed"));
        if (!renderHooked) {
            boolean g6Hooked = HookUtil.hookDeep(clsMenuView, "G6", new Class<?>[0],
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                onBeforeMenuRender(param);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " onBeforeMenuRender error: " + t);
                            }
                        }
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                wireRetranslateClick(param.thisObject);
                            } catch (Throwable t) {
                            }
                        }
                    });
            XposedBridge.log(TAG + " menu G6 hook " + (g6Hooked ? "installed" : "NOT installed"));
        }
        // 26.12.01 点击分发：菜单项点击由通用 listener m9d.h(hb6) 处理（hb6.a 是 id）。
        // hook 它，若 id 是我们自定义的「显示/隐藏译文」「重新翻译」就就地执行。
        try {
            Class<?> m9d = firstClass(cl, "m9d");
            if (m9d != null) {
                // m9d 实现接口 j6b，点击回调方法名可能是 h(Object)。
                final String[] cbNames = {"h", "b"};
                boolean hookedM9d = false;
                for (String cb : cbNames) {
                    if (HookUtil.hookDeep(m9d, cb, new Class<?>[]{Object.class},
                            new XC_MethodHook() {
                                @Override
                                protected void beforeHookedMethod(MethodHookParam param) {
                                    try {
                                        Object item = param.args.length > 0 ? param.args[0] : null;
                                        if (item == null) return;
                                        Object idObj = getField(item, "a");
                                        if (!(idObj instanceof Integer)) return;
                                        int id = ((Integer) idObj).intValue();
                                        if (id != MENU_SHOW_ORIGINAL && id != MENU_SHOW_TRANSLATED
                                                && id != MENU_RETRANSLATE) {
                                            return;
                                        }
                                        // 菜单对象在 m9d.b 字段里（构造器第 2 参），或被点 item 无菜单引用时退回走 menu owner 查找。
                                        Object menuObj = getField(param.thisObject, "b");
                                        if (menuObj == null || clsMenuView == null
                                                || !clsMenuView.isInstance(menuObj)) {
                                            menuObj = null;
                                        }
                                        Object vv3r = menuObj == null ? null : getField(menuObj, "V1");
                                        Object msgIdr = vv3r == null ? null : getField(vv3r, "b");
                                        String keyr = msgIdr == null ? null : messageKey(msgIdr);
                                        if (id == MENU_RETRANSLATE) {
                                            retranslate(menuObj, vv3r, msgIdr, keyr, storeFor(menuObj));
                                        } else {
                                            toggleTranslation(menuObj, vv3r, msgIdr, keyr, id);
                                        }
                                        param.setResult(null);
                                    } catch (Throwable t) {
                                        XposedBridge.log(TAG + " m9d click hook error: " + t);
                                    }
                                }
                            })) {
                        hookedM9d = true;
                        break;
                    }
                }
                XposedBridge.log(TAG + " m9d click hook " + (hookedM9d ? "installed" : "NOT installed"));
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " m9d hook install fail: " + t);
        }

        Class<?> clsXt3 = firstClass(cl, "ow3", "xt3");
        if (clsXt3 == null) {
            XposedBridge.log(TAG + " C6 param class not found, menu click hook skipped");
            return;
        }
        boolean c6Hooked = HookUtil.hookDeep(clsMenuView, "C6",
                new Class<?>[]{int.class, clsVv3, clsXt3, boolean.class},
                new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            Object aid = param.args.length > 0 ? param.args[0] : null;
                            if (onMenuClick(param)) {
                                param.setResult(null);
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + " onMenuClick error: " + t);
                        }
                    }
                });
    }

    /** 造一个菜单项：新版 Zalo 菜单项类是 b96(int id, String label, int icon)，
     *  旧版走 u56.b/zag.a 工厂。返回对象必须能被塞进菜单 X1 而类型一致。 */
    /** 菜单渲染后，遍历 View 树找到“重新翻译”文本项，直接挂 OnClickListener。
     *  绕开 Zalo 混淆的点击分发，纯 View 操作，不依赖任何混淆方法签名。 */
    /** 从被点 View 向上找 MessageContextMenuView 实例。 */
    private static Object findMenuOwner(View v) {
        try {
            View p = v;
            for (int i = 0; i < 15 && p != null; i++) {
                if (clsMenuView != null && clsMenuView.isInstance(p)) return p;
                Object parent = p.getParent();
                p = parent instanceof View ? (View) parent : null;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void wireRetranslateClick(final Object menuObj) {
        if (!(menuObj instanceof View)) return;
        final View root = (View) menuObj;
        root.post(new Runnable() {
            @Override
            public void run() {
                try {
                    wireTextClick(root, menuObj);
                } catch (Throwable t) {
                }
            }
        });
    }

    private static void wireTextClick(View v, final Object menuObj) {
        if (v instanceof android.widget.TextView) {
            android.widget.TextView tv = (android.widget.TextView) v;
            CharSequence t = tv.getText();
            if (t != null && "重新翻译".contentEquals(t)) {
                tv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View w) {
                        try {
                            Object vv3 = getField(menuObj, "V1");
                            Object msgId = vv3 == null ? null : getField(vv3, "b");
                            String key = msgId == null ? null : messageKey(msgId);
                            retranslate(menuObj, vv3, msgId, key, storeFor(menuObj));
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + " retranslate click error: " + t);
                        }
                    }
                });
                return;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                wireTextClick(g.getChildAt(i), menuObj);
            }
        }
    }

    private static Object makeMenuItem(int id, int icon, int color, CharSequence label, Context ctx) {
        // 26.12.01 菜单项：hb6(int id, String label, int icon)
        try {
            Class<?> hb6 = Class.forName("hb6", false, zaloCl);
            java.lang.reflect.Constructor<?> ctor = hb6.getConstructor(
                    int.class, String.class, int.class);
            return ctor.newInstance(id, label == null ? "" : label.toString(), icon);
        } catch (Throwable ignored) {
        }
        // 旧版 b96 构造器
        try {
            Class<?> b96 = Class.forName("b96", false, zaloCl);
            java.lang.reflect.Constructor<?> ctor = b96.getConstructor(
                    int.class, String.class, int.class);
            return ctor.newInstance(id, label == null ? "" : label.toString(), icon);
        } catch (Throwable ignored) {
        }
        // 回退：旧工厂（静态或实例）
        if (mU56b == null) return null;
        try {
            if (java.lang.reflect.Modifier.isStatic(mU56b.getModifiers())) {
                return mU56b.invoke(null, id, icon, color, label);
            }
            if (menuFactoryInstance == null) {
                synchronized (MessageHook.class) {
                    if (menuFactoryInstance == null) {
                        menuFactoryInstance = mU56b.getDeclaringClass()
                                .getConstructor(Context.class).newInstance(ctx);
                    }
                }
            }
            return mU56b.invoke(menuFactoryInstance, id, icon, color, label);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void onBeforeMenuRender(XC_MethodHook.MethodHookParam param) throws Exception {
        Object menu = param.thisObject;
        if (menusDone.containsKey(menu)) {
            return;
        }
        Object vv3 = getField(menu, "V1");
        if (vv3 == null) {
            return;
        }
        String text = (String) getField(vv3, "f");
        if (text == null || text.length() == 0) {
            return;
        }
        // hasTranslation 同时识别 26.12.01 的 h04.n3 与旧版 o3 注入。
        boolean shown = hasTranslation(vv3);
        Context menuCtx = null;
        try { menuCtx = (Context) callMethod(menu, "getContext"); } catch (Throwable ignored) {}
        List<Object> items = new ArrayList<Object>();
        if (shown) {
            // 显示布局已改为“原文在上、译文在下”：译文显示中 -> 给“隐藏译文”
            // （点后 gmg.c=false 或 o3.c=false，只显示原文）。
            Object item = makeMenuItem(MENU_SHOW_ORIGINAL, iconTranslate, colorB60, "隐藏译文", menuCtx);
            if (item != null) {
                items.add(item);
            }
        } else {
            // 无译文时给“重新翻译”，点后强制走一次翻译。
            Object item = makeMenuItem(MENU_RETRANSLATE, iconTranslate, colorB60, "重新翻译", menuCtx);
            if (item != null) {
                items.add(item);
            }
        }
        if (!items.isEmpty()) {
            Object x1 = getField(menu, "X1");
            if (x1 instanceof List) {
                ((List) x1).addAll(items);
                menusDone.put(menu, Boolean.TRUE);
            }
        }
    }

    /** 返回 true = 已处理，拦截原生分发。 */
    private static boolean onMenuClick(XC_MethodHook.MethodHookParam param) throws Exception {
        int id = ((Integer) param.args[0]).intValue();
        if (id != MENU_SHOW_ORIGINAL && id != MENU_SHOW_TRANSLATED
                && id != MENU_RETRANSLATE) {
            return false;
        }
        Object menu = param.thisObject;
        Object vv3 = param.args[1];
        if (vv3 == null) {
            return true;
        }
        TranslateStore st = storeFor(menu);
        String key = null;
        Object msgId = getField(vv3, "b");
        if (msgId != null) {
            key = messageKey(msgId);
        }
        if (id == MENU_RETRANSLATE) {
            retranslate(menu, vv3, msgId, key, st);
            return true;
        }
        if (id == MENU_SHOW_ORIGINAL) {
            // 隐藏译文：26.12.01 走 n3.c=false（gmg），旧版走 o3.c=false。
            setTranslationShown(vv3, false);
            if (st != null && key != null) {
                st.setHidden(key, true);
            }
            rebindChat(menu);
            return true;
        }
        if (id == MENU_SHOW_TRANSLATED) {
            setTranslationShown(vv3, true);
            if (st != null && key != null) {
                st.setHidden(key, false);
            }
            rebindChat(menu);
            return true;
        }
        return true;
    }

    /** 设置译文显示/隐藏。26.12.01（injectedFallback 模式）：译文拼在 f 里，
     *  隐藏 = 还原 f 为纯原文；显示 = 重新拼回原文\n译文。旧版：o3.c 开关。 */
    private static void setTranslationShown(Object vv3, boolean show) throws Exception {
        if (injectedFallback.containsKey(vv3)) {
            if (!show) {
                String pure = origByVv3.get(vv3);
                if (pure == null) {
                    String cur = (String) getField(vv3, "f");
                    pure = (cur == null) ? "" : cur;
                    int nl = cur == null ? -1 : cur.indexOf('\n');
                    if (nl > 0) pure = cur.substring(0, nl);
                    origByVv3.put(vv3, pure);
                }
                setField(vv3, "f", pure);
                injectedFallback.remove(vv3); // 隐藏后视为无译文，菜单下次给「重新翻译」
            }
            // show=true 时：injectedFallback 已在，译文本就在 f 里，无需处理。
            return;
        }
        Object n3 = getField(vv3, "n3");
        if (n3 != null) {
            setField(n3, "c", Boolean.valueOf(show));
            return;
        }
        Object o3 = getField(vv3, "o3");
        if (o3 != null) {
            setField(o3, "c", Boolean.valueOf(show));
        }
    }

    /** 菜单点击「显示/隐藏译文」的统一处理（供 m9d 点击 hook 调用）。 */
    private static void toggleTranslation(Object menu, Object vv3, Object msgId,
            String key, int id) throws Exception {
        if (vv3 == null) {
            return;
        }
        TranslateStore st = storeFor(menu);
        if (id == MENU_SHOW_ORIGINAL) {
            setTranslationShown(vv3, false);
            if (st != null && key != null) {
                st.setHidden(key, true);
            }
            rebindChat(menu);
        } else if (id == MENU_SHOW_TRANSLATED) {
            setTranslationShown(vv3, true);
            if (st != null && key != null) {
                st.setHidden(key, false);
            }
            rebindChat(menu);
        }
    }

    /** 让列表重绑可见行（切换原文/译文后刷新显示）。 */
    /** 长按“重新翻译”：清掉旧译文和缓存，强制重新走一次翻译 API。 */
    /** hook 消息行的 dispatchTouchEvent：ACTION_UP 时触发点按翻译/切换。
     *  触摸分发不依赖 OnClickListener，不会被 Zalo getView 覆盖。 */
    private static void installRowClickHook() {
        final XC_MethodHook tapHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    MotionEvent ev = (MotionEvent) param.args[0];
                    if (ev == null || ev.getAction() != MotionEvent.ACTION_UP) return;
                    Object obj = param.thisObject;
                    if (!(obj instanceof View)) return;
                    // 从被点 View 向上找消息行 ChatRow
                    View row = null;
                    View p = (View) obj;
                    for (int i = 0; i < 12 && p != null; i++) {
                        if (clsChatRow != null && clsChatRow.isInstance(p)) { row = p; break; }
                        Object parent = p.getParent();
                        p = parent instanceof View ? (View) parent : null;
                    }
                    if (row == null) return;
                    long now = System.currentTimeMillis();
                    if (row == lastTapView && now - lastTapMs < 400) return;
                    lastTapView = row;
                    lastTapMs = now;
                    onRowTranslateClick(row);
                } catch (Throwable ignored) {
                }
            }
        };
        boolean hooked = HookUtil.hookDeep(android.view.View.class, "dispatchTouchEvent",
                new Class<?>[]{MotionEvent.class}, tapHook);
        XposedBridge.log(TAG + " row click hook(View) " + (hooked ? "installed" : "FAILED"));
    }

    /** 单击一条消息：无译文->强制翻译；有译文->切换显示/隐藏。 */
    private static void onRowTranslateClick(View row) throws Exception {
        Object vv3 = callMethod(row, "getMessage");
        if (vv3 == null) return;
        Object msgId = getField(vv3, "b");
        if (msgId == null) return;
        String key = messageKey(msgId);
        if (key == null) return;
        TranslateConfig cfg = TranslateConfig.loadForHookFresh();
        if (cfg == null) return;
        String target = cfg.incomingTargetLang != null && cfg.incomingTargetLang.length() > 0
                ? cfg.incomingTargetLang : "zh";
        // 点消息 = 强制重新翻译（无论当前有没有译文）
        String text = (String) getField(vv3, "f");
        if (text == null || text.trim().length() < 2) return;
        if (!cfg.hasApi()) {
            Toast.makeText(row.getContext(), "请先在设置里配置翻译引擎", Toast.LENGTH_SHORT).show();
            return;
        }
        TranslateStore st = storeFor(row);
        // 兜底模式下译文被拼进了 f：用保存的纯原文，不再从 f 拆
        if (injectedFallback.containsKey(vv3)) {
            String pure = origByVv3.get(vv3);
            if (pure != null) {
                text = pure;
                setField(vv3, "f", pure);
            } else {
                int nl = text.indexOf('\n');
                if (nl > 0) { text = text.substring(0, nl); setField(vv3, "f", text); }
            }
            injectedFallback.remove(vv3);
        }
        if (st != null) st.removeCached(text, "auto", target);
        // 不清空旧译文：翻译失败时保持原样；回包时靠 forceRefresh 标记允许覆盖
        forceRefresh.put(vv3, Boolean.TRUE);
        String threadId = (String) getField(msgId, "c");
        if (enqueueTranslation(row, vv3, msgId, key, text, threadId,
                detectedLang(vv3), -1L, target, true)) {
            Toast.makeText(row.getContext(), "正在翻译…", Toast.LENGTH_SHORT).show();
        }
    }

    private static void retranslate(final Object menu, final Object vv3,
            final Object msgId, final String key, final TranslateStore st) {
        try {
            TranslateConfig cfg = TranslateConfig.loadForHookFresh();
            if (cfg == null || !cfg.enabled || !cfg.hasApi()) return;
            final String target = cfg.incomingTargetLang != null && cfg.incomingTargetLang.length() > 0
                    ? cfg.incomingTargetLang : "zh";
            String orig = (String) getField(vv3, "f");
            // 兜底注入模式：用保存的纯原文还原，不再拆 f（避免拆错边界）
            if (injectedFallback.containsKey(vv3)) {
                String pure = origByVv3.get(vv3);
                if (pure != null) { orig = pure; setField(vv3, "f", pure); }
                else if (orig != null) {
                    int nl = orig.indexOf('\n');
                    if (nl > 0) { orig = orig.substring(0, nl); setField(vv3, "f", orig); }
                }
                injectedFallback.remove(vv3);
            }
            // 原生槽位模式：清掉 o3（旧版）与 n3（26.12.01 的 gmg），
            // 这样 setMessage 时 hasTranslation=false 才会重翻。
            setField(vv3, "o3", null);
            setField(vv3, "n3", null);
            if (st != null && orig != null) {
                st.removeCached(orig, "auto", target);
                st.setHidden(key, false);
            }
            final Object row = findRowForMessage(msgId);
            if (row != null) {
                String text = (String) getField(vv3, "f");
                String threadId = (String) getField(msgId, "c");
                inFlight.remove(key); // 允许强制重翻覆盖在途旧请求
                enqueueTranslation(row, vv3, msgId, key, text, threadId,
                        detectedLang(vv3), -1L, target, true);
            }
            rebindChat(menu);
            XposedBridge.log(TAG + " retranslate requested key=" + key);
        } catch (Throwable t) {
            XposedBridge.log(TAG + " retranslate fail: " + t);
        }
    }

    /** 从可见行里找到绑定了指定消息的行。 */
    private static Object findRowForMessage(Object msgId) {
        if (msgId == null) return null;
        try {
            for (Map.Entry<View, RowInfo> e : rowByView.entrySet()) {
                RowInfo info = e.getValue();
                if (info != null && info.msgId != null && info.msgId.equals(msgId)) {
                    return e.getKey();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void rebindChat(final Object menu) {
        mainHandler().post(new Runnable() {
            @Override
            public void run() {
                try {
                    Object chatView = getField(menu, "T1");
                    if (chatView == null) {
                        return;
                    }
                    Object adapter = getField(chatView, "J1");
                    if (adapter != null) {
                        callMethod(adapter, "notifyDataSetChanged");
                    }
                } catch (Throwable t) {
                    XposedBridge.log(TAG + " rebindChat fail: " + t);
                }
            }
        });
    }

    // ============================================================
    // 3. 输入框边“译”按钮：点按把中文翻成越语填回输入框，不自动发送
    //    （WATransChat 式样：翻译先在输入框里看得见、改得了，发送就是普通一次点击，
    //    模块不再拦截、不后台代发，从根上规避错发。）
    // ============================================================

    private static void installTranslateButton(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        final ClassLoader cl = lpparam.classLoader;
        if (clsChatView == null) {
            clsChatView = Class.forName("com.zing.zalo.ui.chat.ChatView", false, cl);
        }
        if (clsChatInputBar == null) {
            clsChatInputBar = Class.forName("com.zing.zalo.ui.chat.widget.inputbar.ChatInputBar", false, cl);
        }
        final Class<?> clsInputBar = clsChatInputBar;
        // 主路径：构造完字段（a/i/q）就挂按钮，不依赖 attach 时机。
        // 构造签名含混淆类型（z34/s64/nh7），按参数个数（5 个）找构造方法直接 hook。
        try {
            Constructor<?> target = null;
            for (Constructor<?> c : clsInputBar.getDeclaredConstructors()) {
                if (c.getParameterTypes().length == 5) {
                    target = c;
                    break;
                }
            }
            if (target != null) {
                // 构造方法的参数类型从反射拿到，直接传给 findAndHookConstructor。
                Class<?>[] ptypes = target.getParameterTypes();
                Object[] hookArgs = new Object[ptypes.length + 1];
                for (int k = 0; k < ptypes.length; k++) {
                    hookArgs[k] = ptypes[k];
                }
                hookArgs[ptypes.length] = new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            attachTranslateButton(param.thisObject);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + " attachTranslateButton error: " + t);
                        }
                    }
                };
                XposedHelpers.findAndHookConstructor(clsInputBar, hookArgs);
            } else {
                XposedBridge.log(TAG + " translate button: no 5-arg ctor found");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " translate button ctor hook fail: " + t);
        }
        // 兜底：attach 时再挂一次（构造 hook 万一没命中时补上；靠表去重）。
        // onAttachedToWindow 声明在 View，不在 Zalo 的输入栏类上。
        // Vector legacy 桥只查本类，findAndHookMethod 会抛 NoSuchMethodError。
        if (!HookUtil.hookDeep(clsInputBar, "onAttachedToWindow", new Class<?>[0],
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            attachTranslateButton(param.thisObject);
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + " attachTranslateButton error: " + t);
                        }
                    }
                })) {
            XposedBridge.log(TAG + " onAttachedToWindow hook unavailable (ctor hook still active)");
        }
        XposedBridge.log(TAG + " ChatInputBar translate button hook installed");
    }

    /** 输入栏挂上后加一个“译”字按钮（只加一次；进出会话重复 attach 时靠表去重）。 */
    private static void attachTranslateButton(Object bar) throws Exception {
        if (bar == null || translateBtnDone.containsKey(bar)) {
            return;
        }
        // onAttachedToWindow 是从 View 继承的方法，hook 会对所有 View 触发；只处理 ChatInputBar。
        if (clsChatInputBar != null && !clsChatInputBar.isInstance(bar)) {
            return;
        }
        Object container = getField(bar, "a");   // FrameLayout 行容器
        Object edit = getField(bar, "i");        // 输入框 EditText
        Object sendBtn = getField(bar, "q");     // 发送按钮
        if (!(container instanceof ViewGroup) || !(edit instanceof View) || !(sendBtn instanceof View)) {
            return;
        }
        final ViewGroup row = (ViewGroup) container;
        final View input = (View) edit;
        final View send = (View) sendBtn;
        final Context ctx = row.getContext();
        // 发送按钮宽度（构造时写在 LayoutParams 里）= 右边距，让按钮落在发送键左边、不盖输入文字。
        int sendW = 0;
        try {
            ViewGroup.LayoutParams lp = send.getLayoutParams();
            if (lp != null) {
                sendW = lp.width;
            }
        } catch (Throwable ignored) {
        }
        if (sendW <= 0) {
            sendW = dp(ctx, 48);
        }
        final int gap = dp(ctx, 8);
        final int btnW = dp(ctx, 40);
        final int btnH = dp(ctx, 32);

        final TextView btn = new TextView(ctx);
        btn.setText("译");
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTextColor(0xFFFFFFFF);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF0068FF);
        bg.setCornerRadius(dp(ctx, 16));
        btn.setBackground(bg);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                btnW, btnH, Gravity.END | Gravity.CENTER_VERTICAL);
        blp.rightMargin = sendW + gap;
        row.addView(btn, blp);
        // 输入框右内边距让出按钮位置，避免文字被按钮盖住（只加一次，靠 translateBtnDone 去重）。
        input.setPadding(input.getPaddingLeft(), input.getPaddingTop(),
                input.getPaddingRight() + btnW + gap * 2, input.getPaddingBottom());
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onTranslateButtonClick(input, btn);
            }
        });
        translateBtnDone.put(bar, Boolean.TRUE);
        XposedBridge.log(TAG + " translate button attached");
    }

    /** “译”按钮点击：中文翻成“‘译’按钮默认翻译”选的语言填回输入框，不发送。 */
    private static void onTranslateButtonClick(final View input, final TextView btn) {
        try {
            // 必须强制重读：loadForHook() 走 hasFileChanged 缓存，改完语言不一定及时跟上
            // （之前取消勾选仍填双语就是这个缓存；这里目标语也是从缓存里取的，改完还翻越南语）。
            TranslateConfig cfg = TranslateConfig.loadForHookFresh();
            // “译”按钮翻成“‘译’按钮默认翻译”面板选的语言（默认越南语）；收到的消息走另一项“默认译文语言”。
            final String target = cfg.outgoingTargetLang != null && cfg.outgoingTargetLang.length() > 0
                    ? cfg.outgoingTargetLang : "vi";
            if ("zh".equals(target)) {
                Toast.makeText(input.getContext(), "默认语言就是中文，无需翻译", Toast.LENGTH_SHORT).show();
                return;
            }
            CharSequence cs = (CharSequence) callMethod(input, "getText");
            final String text = cs == null ? "" : cs.toString();
            if (text.trim().length() == 0) {
                Toast.makeText(input.getContext(), "输入框是空的", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!containsHan(text)) {
                Toast.makeText(input.getContext(),
                        "输入已是" + TranslateConfig.targetLangName(target) + "，无需翻译",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            // 免费引擎不用填 API（hasApi 只对大模型模板有意义），别拦它。
            if ("ai".equals(cfg.engine) && !cfg.hasApi()) {
                Toast.makeText(input.getContext(), "请先在“Zalo中文增强模块设置”里填 API 地址和模型", Toast.LENGTH_LONG).show();
                return;
            }
            final Object chatView = findChatViewAncestor(input);
            final int guardKey = chatView != null
                    ? System.identityHashCode(chatView) : System.identityHashCode(input);
            if (translatingInputs.contains(Integer.valueOf(guardKey))) {
                return;
            }
            translatingInputs.add(Integer.valueOf(guardKey));
            btn.setEnabled(false);
            btn.setText("…");
            final Context ctx = input.getContext();
            final String threadId = chatView != null ? threadByChatView.get(chatView) : null;
            TRANSLATE_POOL.execute(new Runnable() {
                @Override
                public void run() {
                    // “译”按钮是用户主动操作：强制重读配置，勾选改完立即生效，
                    // 不受接收路径的缓存影响（之前取消勾选仍填双语就是缓存没跟上）。
                    TranslateConfig c2 = TranslateConfig.loadForHookFresh();
                    // 目标语必须从新读的配置里取：上面那个 target 是进方法时读的，
                    // 后台线程重读的 c2 里才有最新的语言；之前就是这里漏了，
                    // 改完语言还拿旧的 "vi" 去翻，所以永远只有越南语。
                    final String target2 = c2.outgoingTargetLang != null
                            && c2.outgoingTargetLang.length() > 0
                            ? c2.outgoingTargetLang : "vi";
                    final String ctxStr = recentContext(threadId, text);
                    final String translated = TransRouter.translate(c2, text, "zh", target2, ctxStr);
                    mainHandler().post(new Runnable() {
                        @Override
                        public void run() {
                            translatingInputs.remove(Integer.valueOf(guardKey));
                            btn.setEnabled(true);
                            btn.setText("译");
                            try {
                                CharSequence cur = (CharSequence) callMethod(input, "getText");
                                String curText = cur == null ? "" : cur.toString();
                                if (!text.equals(curText)) {
                                    return; // 用户已改输入，不动
                                }
                                if (translated == null) {
                                    Toast.makeText(ctx, "翻译失败，请重试", Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                TranslateConfig c3 = TranslateConfig.loadForHookFresh();
                                String filled = c3.inputKeepOriginal ? text + "\n" + translated : translated;
                                replaceInputText(input, filled);
                                TranslateStore st = storeFor(input);
                                if (st != null) {
                                    st.putCached(text, "zh", target2, translated);
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " translate-button apply error: " + t);
                            }
                        }
                    });
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + " onTranslateButtonClick error: " + t);
        }
    }

    private static int dp(Context ctx, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                ctx.getResources().getDisplayMetrics());
    }

    /** 整段替换输入框内容（直接改 Editable，不走 setText）。 */
    private static void replaceInputText(Object edit, String text) {
        try {
            android.text.Editable e = (android.text.Editable) callMethod(edit, "getText");
            e.replace(0, e.length(), text);
        } catch (Throwable t) {
            XposedBridge.log(TAG + " replaceInputText fail: " + t);
        }
    }

    // ============================================================
    // 工具
    // ============================================================

    private static Handler mainHandler() {
        if (mainHandler == null) {
            mainHandler = new Handler(Looper.getMainLooper());
        }
        return mainHandler;
    }

    /** 懒取模块本地存储（用宿主进程的 Context，存在 Zalo 自身 prefs 里）。 */
    private static TranslateStore storeFor(Object anyView) {
        try {
            if (store == null) {
                Context ctx = ((View) anyView).getContext();
                if (ctx != null) {
                    store = new TranslateStore(ctx.getApplicationContext());
                }
            }
            return store;
        } catch (Throwable t) {
            XposedBridge.log(TAG + " storeFor fail: " + t);
            return null;
        }
    }

    /** 沿父链找 ChatView（输入框/发送键的宿主）。 */
    private static Object findChatViewAncestor(View v) {
        try {
            View p = v;
            for (int i = 0; i < 12 && p != null; i++) {
                if (clsChatView != null && clsChatView.isInstance(p)) {
                    return p;
                }
                Object parent = p.getParent();
                p = parent instanceof View ? (View) parent : null;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 上下文条目：seq 为全局递增序号，text 为原文。 */
    private static class CtxEntry {
        final long seq;
        final String text;

        CtxEntry(long seq, String text) {
            this.seq = seq;
            this.text = text;
        }
    }

    /**
     * 记录一条原文进会话上下文。
     * 按消息键去重：同一条消息重复绑定（RecyclerView 复用/重绑）不再重复记录。
     *
     * 排序说明（局限）：逆向文档里没有可用的消息时间戳字段——vv3.k 是否为
     * 时间戳未锁定（仅一处区间比较证据），MessageId.u()/w() 是 clientMsgId/
     * globalMsgId 的数字解析、不是时间戳。故用全局递增序号排序；上翻历史
     * 混进旧消息时，序号仍能保证取到的是最近绑定的 N 条，而不是队列顺序。
     */
    private static void recordRecent(String threadId, String msgKey, String text) {
        if (threadId == null || msgKey == null || text == null) {
            return;
        }
        LinkedHashMap<String, CtxEntry> m = recentByThread.get(threadId);
        if (m == null) {
            if (recentByThread.size() >= 8) {
                String first = null;
                for (String k : recentByThread.keySet()) {
                    first = k;
                    break;
                }
                if (first != null) {
                    recentByThread.remove(first);
                }
            }
            m = new LinkedHashMap<String, CtxEntry>();
            recentByThread.put(threadId, m);
        }
        synchronized (m) {
            if (m.containsKey(msgKey)) {
                return; // 同一条消息重复绑定，不重复记录
            }
            m.put(msgKey, new CtxEntry(ctxSeq.incrementAndGet(), text));
            while (m.size() > CONTEXT_SIZE) {
                String eldest = null;
                for (String k : m.keySet()) {
                    eldest = k;
                    break;
                }
                if (eldest == null) {
                    break;
                }
                m.remove(eldest);
            }
        }
    }

    /** 取同一会话最近 CONTEXT_SIZE 条原文（按序号取最近的，排除当前句）。 */
    private static String recentContext(String threadId, String current) {
        if (threadId == null) {
            return null;
        }
        LinkedHashMap<String, CtxEntry> m = recentByThread.get(threadId);
        if (m == null || m.isEmpty()) {
            return null;
        }
        List<CtxEntry> entries;
        synchronized (m) {
            entries = new ArrayList<CtxEntry>(m.values());
        }
        // 按序号排序（不只依赖队列顺序），取最近 N 条
        Collections.sort(entries, new java.util.Comparator<CtxEntry>() {
            @Override
            public int compare(CtxEntry a, CtxEntry b) {
                return a.seq < b.seq ? -1 : (a.seq > b.seq ? 1 : 0);
            }
        });
        int from = Math.max(0, entries.size() - CONTEXT_SIZE);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < entries.size(); i++) {
            String s = entries.get(i).text;
            if (current != null && current.equals(s)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(s);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 是否含汉字（CJK 统一表意文字区）。 */
    static boolean containsHan(String s) {
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if ((cp >= 0x4E00 && cp <= 0x9FFF)
                    || (cp >= 0x3400 && cp <= 0x4DBF)
                    || (cp >= 0xF900 && cp <= 0xFAFF)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    // ---- 反射小工具（全部内部 try/catch，失败返回 null/默认值） ----

    /** 反射调方法（不用 XposedHelpers.callMethod：模块自带 stub 里没有它，
     *  运行时框架版签名也可能因版本而异；java.lang.reflect 永远可用）。 */
    static Object callMethod(Object obj, String name, Object... args) throws Exception {
        Class<?> c = obj.getClass();
        Method m = null;
        try {
            Class<?>[] types = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) {
                types[i] = args[i] == null ? Object.class : args[i].getClass();
            }
            m = c.getMethod(name, types);
        } catch (NoSuchMethodException e) {
            for (Method dm : c.getDeclaredMethods()) {
                if (dm.getName().equals(name) && dm.getParameterTypes().length == args.length) {
                    m = dm;
                    break;
                }
            }
            if (m == null) {
                throw e;
            }
        }
        m.setAccessible(true);
        return m.invoke(obj, args);
    }

    static Object getField(Object obj, String name) {
        try {
            Field f = obj.getClass().getField(name);
            return f.get(obj);
        } catch (Throwable t) {
            try {
                Field f = obj.getClass().getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (Throwable t2) {
                return null;
            }
        }
    }

    static void setField(Object obj, String name, Object value) throws Exception {
        try {
            Field f = obj.getClass().getField(name);
            f.set(obj, value);
        } catch (Throwable t) {
            Field f = obj.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(obj, value);
        }
    }

    static int staticInt(String clsName, String field, int def) {
        try {
            Class<?> c = Class.forName(clsName, false, zaloCl);
            Field f = c.getField(field);
            return f.getInt(null);
        } catch (Throwable t) {
            try {
                Class<?> c = Class.forName(clsName, false, zaloCl);
                Field f = c.getDeclaredField(field);
                f.setAccessible(true);
                return f.getInt(null);
            } catch (Throwable t2) {
                XposedBridge.log(TAG + " staticInt " + clsName + "." + field + " fail");
                return def;
            }
        }
    }
}
