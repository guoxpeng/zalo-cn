package com.zalocn;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 被撤回的消息：显示「消息被撤回」+ 淡黄色原文。
 *
 * 【Zalo 的实际行为（会话库 ChatContent 实测，2026-12-10）】
 *
 * 对方（小号）撤回一条消息后，主号侧的会话库里留下**两条**记录：
 *   原消息行    MsgType=0   MsgStatus=4   **MsgContent 原文完整保留**
 *   撤回提示行  MsgType=36  MsgStatus=4   内容空
 *
 * Zalo 进程里的消息对象 ry3 对应字段完全一致：
 *   ry3.p = MsgType（0=普通消息，36=撤回提示行）
 *   ry3.s = MsgStatus（3=正常，4=被撤回/删除）
 *   ry3.f = 消息文本（原文）
 *
 * 实测样本（主号与小号的会话）：
 *   seq=16 p=36 s=4 f=""                     ← 撤回提示行
 *   seq=15 p=36 s=4 f=""                     ← 撤回提示行
 *   seq=14 p=36 s=4 f=""                     ← 撤回提示行
 *   seq=13 p=0  s=4 f="继续测试"              ← 被撤回的原消息，原文在！
 *   seq=12 p=36 s=4 f=""                     ← 撤回提示行
 *   seq=11 p=0  s=4 f="再来一条"              ← 被撤回的原消息
 *   seq=10 p=36 s=4 f=""                     ← 撤回提示行
 *   seq=9  p=0  s=4 f="现在是测试信息…"        ← 被撤回的原消息
 *   seq=8  p=36 s=4 f=""                     ← 撤回提示行
 *   seq=7  p=0  s=3 f="你的意思是？"          ← 正常消息（s=3）
 *
 * 【因此识别被撤回的原消息只需两个条件】
 *   ry3.p == 0（不是撤回提示行） 且 ry3.s == 4（MsgStatus=被撤回）
 *   原文就在它自己的 ry3.f 里 —— **零配对、零猜测、不依赖渲染顺序、不需要存档库**。
 *
 * 【为什么之前一直显示错】
 *   早前做法是在撤回提示行（ChatRowUndo）上按「序号 -1」去找原消息再拼上去，
 *   而 Zalo 界面本来就会把原消息行照常显示一遍 —— 于是同一句话显示两次，
 *   而且序号 -1 找的是「上一条消息」，不是「被撤回的那条」，会张冠李戴。
 *   现在改成直接在被撤回的原消息行上处理：把它的文本换成「消息被撤回 + 原文」，
 *   原文那行用淡黄色区分。
 */
final class RecallOriginal {

    private RecallOriginal() {
    }

    private static final String TAG = "ZALO-ZH";

    /** 撤回提示行的消息类型（MsgType=36）。 */
    private static final int MSG_TYPE_RECALLED = 36;

    /** [临时诊断] 字段语义确认用。 */
    private static final java.util.concurrent.atomic.AtomicInteger DIAG7 =
            new java.util.concurrent.atomic.AtomicInteger(0);

    static void enableDiag7(int n) {
        // 诊断开关已停用
    }

    /** 被撤回标记（MsgStatus=4）。正常消息是 3。 */
    private static final int MSG_STATUS_RECALLED = 4;

    /** 「消息被撤回」的提示文字。 */
    private static final String RECALL_LABEL = "消息被撤回";

    /** 取「消息被撤回」提示文字。 */
    static String recalledLabel() {
        return RECALL_LABEL;
    }

    /**
     * 缓存上限保护。
     *
     * 这些表都是「会话内消息」的进程内缓存，正常条目不多，
     * 但长时间使用 / 大量会话会让它们无限增长（内存泄漏）。
     * 超过阈值就整体清空 —— 这些缓存本来就是「有则用、无则重查」，
     * 清空不影响正确性。
     */
    private static final int CACHE_LIMIT = 2000;

    /** 检查各缓存大小，超限就清空。 */
    private static void trimCaches() {
        try {
            if (ORIGINAL_BY_KEY.size() > CACHE_LIMIT) {
                ORIGINAL_BY_KEY.clear();
            }
            if (CLI_BY_SEQ.size() > CACHE_LIMIT) {
                CLI_BY_SEQ.clear();
            }
            if (TYPE_BY_SEQ.size() > CACHE_LIMIT) {
                TYPE_BY_SEQ.clear();
            }
            if (STATUS_BY_SEQ.size() > CACHE_LIMIT) {
                STATUS_BY_SEQ.clear();
            }
            if (WAITING_PREV.size() > 200) {
                WAITING_PREV.clear();
            }
            if (WAITING_ARCHIVE.size() > 200) {
                WAITING_ARCHIVE.clear();
            }
            if (ROW_SEQ.size() > CACHE_LIMIT) {
                ROW_SEQ.clear();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 撤回原文的着色（淡黄）。 */
    private static int originalColor = 0xFFFFF0B3;

    /**
     * 是否启用「被撤回消息显示原文」。
     * 值来自设置页的「撤回信息抓取」开关，通过配置桥（HostConfigBridge）传到 Zalo 进程。
     */
    private static volatile Boolean enabled = null;

    /** 开关是否开启（没读到配置时默认开）。 */
    private static boolean enabledNow() {
        Boolean v = enabled;
        return v == null || v.booleanValue();
    }

    /** 配置桥读到开关后的回调。 */
    static void setEnabled(boolean on) {
        enabled = Boolean.valueOf(on);
    }

    static boolean isEnabled() {
        return enabledNow();
    }

    /** 设置撤回原文颜色（0xAARRGGBB）。 */
    static void setOriginalColor(int argb) {
        originalColor = argb;
    }

    /**
     * 这条消息是不是「被撤回的消息」—— 也就是撤回事件行（p==36）。
     *
     * 【重要纠正（2026-12-10，深挖 smali 实证）】
     *   之前这里写的是「p==0 && s==4」，**那是错的** —— 它精确等于
     *   「对方发来的所有文本消息」，导致每一条对方消息下面都被追加一份
     *   淡黄原文（用户反馈：正常的消息下面也多了一条黄色的复制）。
     *
     *   真相（ry3.smali:6268 实证）：
     *       invoke-virtual {p0}, Lry3;->R3()Z   // R3() = (ry3.c == 我的uid)
     *       if-eqz v3, :cond_254
     *       iput v3, p0, Lry3;->s:I            // 自己发的 -> s=3
     *       :cond_254
     *       const/4 v3, 0x4
     *       iput v3, p0, Lry3;->s:I            // 对方发的 -> s=4
     *   即 **MsgStatus: 3=自己发的, 4=对方发的**，与「被撤回」无关。
     *
     *   真正的被撤回标记是 **MsgType=36 的撤回事件行**（ChatRowUndo 渲染它）。
     *   会话库里对方撤回一条消息后留下两行：
     *       原消息行  rowid=N   MsgType=0   MsgContent 原文完整保留
     *       撤回行    rowid=N+1 MsgType=36  内容空
     *
     *   所以判据必须是 p==36（撤回事件行），绝不碰 p==0 的正文行。
     *
     *   与 {@link #isRecalledPrompt(Object)} 等价，保留此名以兼容旧调用点。
     */
    static boolean isRecalledOriginal(Object msg) {
        return isRecalledPrompt(msg);
    }

    /**
     * 撤回消息 key（threadId|cliMsgId）-> 被撤回的原文。
     *
     * 撤回提示行渲染时靠它取原文，渲染出来就是「消息被撤回\n原文」；
     * 存档回传回来后也存这里，再重绑一次让界面更新。
     * 键就是存档主键，所以存档回传和内存命中用的是同一个 key。
     */
    private static final Map<String, String> ORIGINAL_BY_KEY =
            new ConcurrentHashMap<String, String>();

    /** 行对象 -> 它的会话内序号。 */
    private static final Map<Object, Integer> ROW_SEQ =
            new ConcurrentHashMap<Object, Integer>();

    /** 记住某条撤回消息的原文。 */
    static void putOriginal(String key, String original) {
        if (key == null || key.length() == 0 || original == null
                || original.trim().length() == 0) {
            return;
        }
        ORIGINAL_BY_KEY.put(key, original);
        trimCaches();
    }

    /** 取某条撤回消息的原文。 */
    static String getOriginal(String key) {
        if (key == null || key.length() == 0) {
            return null;
        }
        return ORIGINAL_BY_KEY.get(key);
    }

    /**
     * 会话内序号 -> 消息唯一 id（cliMsgId）。
     * key = threadId + "#" + seq，value = cliMsgId。
     *
     * 【为什么需要它】
     *   撤回提示行（p=36）自己的 cliMsgId 与被撤回消息的 cliMsgId **不一定相同**：
     *     · 同一条消息被改写成撤回（cliMsgId 不变）-> 直接用自己的就能查到
     *     · 另发一条撤回事件（cliMsgId 不同，实测差 2）-> 要用 e-1 那条的 cliMsgId
     *   两种形态在库里都表现为「撤回行 rowid = 原消息 rowid + 1」，
     *   而 ry3.e 就是 rowid，所以被撤回对象 = 撤回行的 e-1。
     */
    private static final Map<String, String> CLI_BY_SEQ =
            new ConcurrentHashMap<String, String>();

    /** (会话, 序号) -> 消息状态 s（MsgStatus）。 */
    private static final Map<String, Integer> STATUS_BY_SEQ =
            new ConcurrentHashMap<String, Integer>();

    /** 取 (会话, 序号) 的 MsgStatus。 */
    private static int statusOfSeq(String threadId, int seq) {
        if (threadId == null || seq <= 0) {
            return -1;
        }
        Integer t = STATUS_BY_SEQ.get(threadId + "#" + seq);
        return t == null ? -1 : t.intValue();
    }

    /**
     * 撤回提示行 -> 等待中的行对象。
     * key = threadId + "#" + (seq-1)（它等的那条消息的序号）。
     *
     * 【为什么要等】
     *   列表自上而下渲染（会话内序号 e 递减），撤回行的 e-1 那条原消息
     *   **还没渲染**，所以它的 cliMsgId 此刻还查不到。
     *   等原消息渲染后（rememberCli）再回来配对。
     */
    private static final Map<String, Object> WAITING_PREV =
            new ConcurrentHashMap<String, Object>();

    /**
     * 消息进入 Zalo 内存时立刻存档（**不依赖渲染**）。
     *
     * 【为什么必须在这里】
     *   渲染时机存档有个致命漏洞：对方发消息后很快撤回，主号侧可能
     *   **还没来得及渲染**那条消息就被撤了 —— 撤回事件到达时原文已经从
     *   ry3.f 里清掉，而存档里也从没进过这条。
     *   结果就是「只显示消息被撤回、没有原文」。
     *   所以要在消息刚解析出来（ry3.x5/v5）就把它记下来。
     *
     * 【会话 id 从哪来】
     *   ry3.b = MessageId(a=cliMsgId, b=glbMsgId, c=会话对方uid, d=另一方)
     *   c 就是存档主键里的 threadId。
     */
    static void onMessageArrived(Object msg, String via) {
        if (!enabledNow() || msg == null) {
            return;
        }
        try {
            String text = (String) getField(msg, "f");
            if (text == null || text.trim().length() == 0) {
                return;      // 空内容（撤回事件）不存档
            }
            Object mid = getField(msg, "b");
            Object a = getField(mid, "a");
            Object c = getField(mid, "c");
            if (a == null || c == null) {
                return;
            }
            String key = String.valueOf(c) + "|" + String.valueOf(a);
            // 进程内缓存：撤回瞬间就能拿到原文，不用等存档落库
            putOriginal(key, text);
            // 同时记下 (会话, 序号) -> cliMsgId，撤回提示行靠它配对 e-1
            try {
                int seq = seqOf(msg);
                if (seq > 0) {
                    CLI_BY_SEQ.put(String.valueOf(c) + "#" + seq, String.valueOf(a));
                    TYPE_BY_SEQ.put(String.valueOf(c) + "#" + seq,
                            Integer.valueOf(intOf(getField(msg, "p"))));
                    STATUS_BY_SEQ.put(String.valueOf(c) + "#" + seq,
                            Integer.valueOf(intOf(getField(msg, "s"))));
                }
            } catch (Throwable ignored) {
            }
            android.util.Log.d(TAG, "archived on arrival: key=" + key
                    + " len=" + text.length());
            // 异步存档（跨进程发给模块进程），保证重新打开会话也能查到
            archiveToModule(key, text, msg);
        } catch (Throwable ignored) {
        }
    }

    /** 把消息原文发给模块进程存档。 */
    private static void archiveToModule(final String key, final String text,
                                        final Object msg) {
        try {
            android.content.Context ctx = HostContext.get();
            if (ctx == null) {
                return;
            }
            String threadId = key.contains("|") ? key.substring(0, key.indexOf('|')) : key;
            String sender = String.valueOf(getField(msg, "c"));
            android.content.Intent i = new android.content.Intent(
                    ArchiveReceiver.ACTION_ARCHIVE_MSG);
            i.setClassName("com.zalocn", "com.zalocn.ArchiveReceiver");
            i.putExtra("threadId", threadId);
            i.putExtra("threadName", "");
            i.putExtra("sender", sender);
            i.putExtra("msgId", key);
            i.putExtra("content", text);
            i.putExtra("timestamp", System.currentTimeMillis());
            i.putExtra("seq", seqOf(msg));
            i.putExtra("cliMsgId", key.contains("|")
                    ? key.substring(key.indexOf('|') + 1) : key);
            ctx.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    /** 记录 (会话, 序号) -> cliMsgId。 */
    static void rememberCli(Object msg) {
        try {
            if (msg == null) {
                return;
            }
            int seq = intOf(getField(msg, "e"));
            if (seq <= 0) {
                return;
            }
            Object mid = getField(msg, "b");
            Object a = getField(mid, "a");
            Object c = getField(mid, "c");
            if (a == null || c == null) {
                return;
            }
            String k = String.valueOf(c) + "#" + seq;
            trimCaches();
            CLI_BY_SEQ.put(k, String.valueOf(a));
            // 同时记下这条消息是不是撤回提示行（p==36）——
            // 撤回提示行要靠 e-1 那条是不是普通消息来决定用谁的 cliMsgId。
            TYPE_BY_SEQ.put(k, Integer.valueOf(intOf(getField(msg, "p"))));
            // 以及 MsgStatus（s）：3=正常，4=被撤回
            STATUS_BY_SEQ.put(k, Integer.valueOf(intOf(getField(msg, "s"))));

            // 有撤回提示行在等这条吗？等到了就把它的存档 key 算出来并去要原文。
            Object waiter = WAITING_PREV.remove(k);
            if (waiter != null) {
                try {
                    Object wmsg = getField(waiter, "i");
                    if (wmsg != null) {
                        String wkey = originalKeyOf(wmsg);
                        if (wkey != null && wkey.length() > 0) {
                            String orig = getOriginal(wkey);
                            if (orig != null) {
                                putOriginal(wkey, orig);
                            } else {
                                requestOriginal(waiter, wkey);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** (会话, 序号) -> 消息类型（p）。 */
    private static final Map<String, Integer> TYPE_BY_SEQ =
            new ConcurrentHashMap<String, Integer>();

    /** 取 (会话, 序号) 的消息类型。 */
    private static int typeOfSeq(String threadId, int seq) {
        if (threadId == null || seq <= 0) {
            return -1;
        }
        Integer t = TYPE_BY_SEQ.get(threadId + "#" + seq);
        return t == null ? -1 : t.intValue();
    }

    /** 取 (会话, 序号) 对应的 cliMsgId。 */
    private static String cliOfSeq(String threadId, int seq) {
        if (threadId == null || seq <= 0) {
            return null;
        }
        return CLI_BY_SEQ.get(threadId + "#" + seq);
    }

    /**
     * 撤回提示行要找的原文：
     *   先看被撤回对象（e-1）的 cliMsgId 对应的存档原文，
     *   再退回自己的 cliMsgId（同一条消息被改写成撤回的情形）。
     */
    /**
     * 被撤回消息自己的存档键：threadId|cliMsgId。
     *
     * 【为什么不需要「往前找 e-1」】
     *   被撤回的消息**自己**在存档里的键就是 threadId|它的 cliMsgId ——
     *   存档是在它还没被撤回时（消息一到达）写下的，用的就是它自己的 cliMsgId。
     *   之前「按 e-1 找」是为**撤回提示行**设计的（提示行的 cliMsgId 和被撤回消息不同），
     *   现在改的是被撤回消息自己那行，所以直接用自己的键。
     */
    static String recalledMessageKey(Object msg) {
        try {
            Object mid = getField(msg, "b");
            Object a = getField(mid, "a");
            Object c = getField(mid, "c");
            if (a == null || c == null) {
                return null;
            }
            return String.valueOf(c) + "|" + String.valueOf(a);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 撤回提示行对应的「被撤回消息」的存档键：threadId|cliMsgId。
     *
     * 【实测依据（2026-12-10，主号侧会话库）】
     *   对方撤回一条消息后，库里留下两行：
     *       原消息行  rowid=N    MsgType=0   MsgContent 原文完整保留
     *       撤回行    rowid=N+1  MsgType=36  内容空
     *   即 **撤回行的 rowid 恒等于被撤回消息的 rowid + 1**。
     *
     * 【这里只算 key，不取内容】
     *   取内容统一走 {@link #findOriginalOf(Object)}，
     *   它会依次尝试：消息对象 -> 进程内缓存 -> Zalo 会话库(rowid-1) -> 模块存档库。
     *
     * 【为什么不用「e-1 那条是不是 s==4」来判断】
     *   之前这么写是因为误以为 s==4 表示「被撤回」；
     *   实际上 s==4 只表示「对方发来的消息」（ry3.smali:6268 实证）。
     *   而且 e（会话内序号）在消息刚到达时是 -1，只在从库读出后才有值，
     *   列表自上而下渲染时撤回行的 e-1 那条可能还没渲染 —— 查不到就是空转。
     *
     * @param msg 撤回提示行（p==36）的消息对象
     * @return threadId|cliMsgId；算不出返回 null
     */
    static String originalKeyOf(Object msg) {
        try {
            Object mid = getField(msg, "b");
            Object c = getField(mid, "c");
            if (c == null) {
                return null;
            }
            String threadId = String.valueOf(c);
            int seq = seqOf(msg);
            // 被撤回消息的 rowid = 撤回行 rowid - 1，
            // 用它去 CLI_BY_SEQ 查那条消息自己的 cliMsgId。
            if (seq > 1) {
                String prevCli = cliOfSeq(threadId, seq - 1);
                if (prevCli != null) {
                    return threadId + "|" + prevCli;
                }
            }
            // 查不到就退回自己的 cliMsgId（形态 B：同一条消息被改写成撤回）
            Object a = getField(mid, "a");
            if (a != null) {
                return threadId + "|" + String.valueOf(a);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 这条消息是不是「撤回提示行」，且对应的是**对方**撤回的消息。
     *
     * 撤回提示行：p == 36。
     * 但 Zalo 里 p=36 也可能是「自己撤回」的通知 —— 那种不该补原文
     * （自己发的消息，原文是自己知道的）。
     *
     * 判据用 ry3.c（发送者 uid）：
     *   对方撤回 -> 撤回提示行的 ry3.c = 对方 uid
     *   自己撤回 -> ry3.c = 我自己的 uid
     * 「我自己」= Zalo 当前登录账号（CoreUtility.i）。
     */
    static boolean isRecalledPrompt(Object msg) {
        if (!enabledNow() || msg == null) {
            return false;
        }
        try {
            // p == 36 的行**只用于渲染撤回提示**，不是普通消息行，
            // 所以在这里改不会碰到任何正常消息。
            // （之前误加 selfUid 判断，导致拿不到登录账号时整段逻辑被跳过。）
            return intOf(getField(msg, "p")) == MSG_TYPE_RECALLED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Zalo 当前登录账号 uid。 */
    /**
     * Zalo 当前登录账号的 uid。
     *
     * 【为什么要兜底】
     *   主路径是反射 CoreUtility.i（Zalo 内部保存登录 uid 的静态字段）。
     *   万一反射被拦（混淆改名 / 类加载时机不对），后面所有
     *   「按我的 uid 定位会话库」「判断是不是对方发的」都会失效，
     *   整个撤回原文功能就废了。
     *
     *   兜底：Zalo 的会话库目录名就是自己的 uid ——
     *   /data/data/com.zing.zalo/databases/<我的uid>/<对方uid>.db
     *   （这个布局已实测确认）。列出那些**纯数字**的子目录即可。
     *
     * @return 我的 uid；取不到返回 null
     */
    private static String selfUid() {
        try {
            Class<?> core = Class.forName("com.zing.zalocore.CoreUtility", false,
                    HostContext.get() == null ? RecallOriginal.class.getClassLoader()
                            : HostContext.get().getClassLoader());
            java.lang.reflect.Field f = core.getField("i");
            Object v = f.get(null);
            if (v instanceof String && ((String) v).length() > 0) {
                return (String) v;
            }
        } catch (Throwable t) {
            // 反射失败，走下面的目录兜底
        }
        return selfUidFromDatabasesDir();
    }

    /**
     * 兜底：从 /data/data/com.zing.zalo/databases/ 下找**纯数字**的目录名。
     * 那些就是登录账号的 uid（会话库按 uid 分目录）。
     */
    private static String selfUidFromDatabasesDir() {
        try {
            java.io.File dir = new java.io.File("/data/data/com.zing.zalo/databases");
            java.io.File[] kids = dir.listFiles();
            if (kids == null) {
                return null;
            }
            for (int i = 0; i < kids.length; i++) {
                if (!kids[i].isDirectory()) {
                    continue;
                }
                String n = kids[i].getName();
                if (n.length() > 0 && n.length() <= 20 && n.matches("[0-9]+")) {
                    return n;
                }
            }
        } catch (Throwable t) {
            // 读不到就返回 null
        }
        return null;
    }

    /** 向模块进程（存档所在）要原文。 */
    static void askArchive(Object row, Object msg) {
        askArchive(row, msg, null);
    }

    /** 向模块进程要原文（key 为空时自己算）。 */
    static void askArchive(Object row, Object msg, String key) {
        try {
            if (key == null) {
                key = originalKeyOf(msg);
            }
            if (key != null && key.length() > 0) {
                requestOriginal(row, key);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 存档主键：threadId|cliMsgId（与 archiveMessage 写入时一致）。 */
    static String archiveKeyOf(Object msg) {
        try {
            Object mid = getField(msg, "b");
            Object a = getField(mid, "a");
            Object c = getField(mid, "c");
            if (a == null || c == null) {
                return null;
            }
            return String.valueOf(c) + "|" + String.valueOf(a);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 直接读 Zalo 自己的会话库，取某条消息的原文。
     *
     * 【为什么这是最可靠的一条路】
     *   对方发完很快撤回时，主号侧可能**还没渲染**那条消息就被撤了 ——
     *   渲染时存档就会漏掉它，原文再也找不回来。
     *   但 Zalo 收到消息时**一定先把它写进本地库**（ChatContent 里 p=0、
     *   MsgContent 是原文），撤回动作才把它清掉。
     *   所以撤回发生时去库里捞，是唯一不依赖渲染时机的办法。
     *
     *   库路径：/data/data/com.zing.zalo/databases/<我的uid>/<对方uid>.db
     *   Zalo 进程读自己的库有权限（模块里 resolveThreadName 就是这么做的）。
     *
     * @param threadId 会话对方 uid
     * @param cliMsgId 消息唯一 id
     */
    private static String readOriginalFromZaloDb(String threadId, String cliMsgId) {
        if (threadId == null || threadId.length() == 0
                || cliMsgId == null || cliMsgId.length() == 0) {
            return null;
        }
        try {
            String self = selfUid();
            if (self == null || self.length() == 0) {
                return null;
            }
            String path = "/data/data/com.zing.zalo/databases/" + self + "/" + threadId + ".db";
            android.database.sqlite.SQLiteDatabase db = null;
            android.database.Cursor cur = null;
            try {
                db = android.database.sqlite.SQLiteDatabase.openDatabase(path, null,
                        android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
                cur = db.rawQuery(
                        "SELECT MsgContent FROM ChatContent WHERE CliMsgId = ? LIMIT 1",
                        new String[]{cliMsgId});
                if (cur != null && cur.moveToFirst()) {
                    String v = cur.getString(0);
                    if (v != null && v.trim().length() > 0) {
                        return v;
                    }
                }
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
        } catch (Throwable t) {
            // 读不到就返回 null，界面上保持「消息被撤回」，不编造内容
        }
        return null;
    }

    /**
     * 同步向模块进程（存档库）取原文。
     * 走 ContentProvider，和配置同步同一条路 —— 可靠。
     */
    /** 【已停用】原本在 UI 线程同步查 provider，会卡 UI，且包可见性下必然失败。 */
    static String readOriginalFromModule(Object row, String key) {
        try {
        return null;   // 已停用：跨进程调用不能放在 UI 线程
    } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 按**会话内序号**从 Zalo 会话库里取被撤回消息的原文。
     *
     * 【实测依据（2026-12-10，主号侧会话库）】
     *   对方撤回一条消息后，库里留下两行：
     *       原消息行  rowid=N    MsgType=0   MsgContent 原文完整保留
     *       撤回行    rowid=N+1  MsgType=36  内容空
     *   即**撤回行的 rowid 恒等于被撤回消息的 rowid + 1**
     *   （本会话 5 条可配对的撤回行全部符合，无一例外）。
     *
     * 【为什么必须走这条路】
     *   之前靠「e-1」去找原消息，但 e 是**会话内序号**，只在从库读出后才有值；
     *   消息刚到达时 e = -1（ry3 构造器里初始化为 -1），
     *   而且列表自上而下渲染，撤回行渲染时 e-1 那条可能还没渲染 ——
     *   于是查不到 cliMsgId，整个功能一直空转。
     *   直接按 rowid-1 查库：不依赖渲染顺序、不依赖猜测。
     *
     * @param threadId 会话对方 uid
     * @param seq      撤回行的会话内序号（= 库里 rowid）
     */
    private static String readOriginalBySeq(String threadId, int seq) {
        if (threadId == null || threadId.length() == 0 || seq <= 1) {
            return null;
        }
        try {
            String self = selfUid();
            if (self == null || self.length() == 0) {
                return null;
            }
            String path = "/data/data/com.zing.zalo/databases/" + self + "/" + threadId + ".db";
            android.database.sqlite.SQLiteDatabase db = null;
            android.database.Cursor cur = null;
            try {
                db = android.database.sqlite.SQLiteDatabase.openDatabase(path, null,
                        android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
                // 被撤回的正文行：rowid = 撤回行 rowid - 1，且 MsgType=0（文本）
                // 【关键过滤】SenderId 必须是**对方**，不能是自己发的：
                //   实测存在「自己撤回自己发的消息」这种形态，
                //   它的撤回行 rowid-1 可能是一条**自己**发的正常消息，
                //   不加这个过滤就会把不相干的消息显示成「被撤回的原文」。
                cur = db.rawQuery(
                        "SELECT MsgContent FROM ChatContent "
                                + "WHERE rowid = ? AND MsgType = 0 AND SenderId <> ? LIMIT 1",
                        new String[]{String.valueOf(seq - 1), self});
                if (cur != null && cur.moveToFirst()) {
                    String v = cur.getString(0);
                    if (v != null && v.trim().length() > 0) {
                        return v;
                    }
                }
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
        } catch (Throwable t) {
            // 读不到就返回 null，界面上保持「消息被撤回」，不编造内容
        }
        return null;
    }

    /**
     * 取「被撤回消息」的原文（统一入口）。
     *
     * 【取值优先级】
     *   1) 撤回瞬间消息对象里还在的原文（ry3.f / ry3.u3）
     *   2) 进程内缓存 ORIGINAL_BY_KEY（之前从存档回填过的）
     *   3) Zalo 自己的会话库（按 rowid-1 精确查被撤回的那条正文行）
     *   4) 模块进程的存档库（异步广播要，回来后 applyRestored 重绘）
     *
     * 【为什么第 3 步按 rowid-1 查】
     *   撤回事件行的 cliMsgId 与被撤回消息的**不是同一个**
     *   （实测库里差 2 ~ 8622 不等），按自己的 cliMsgId 查必然查不到。
     *   可靠关系是：撤回行 rowid = 被撤回消息 rowid + 1。
     *
     * @param msg 撤回事件行的消息对象
     * @return 原文；拿不到返回 null（界面保持「消息被撤回」，不编造）
     */
    static String findOriginalOf(Object msg) {
        try {
            if (msg == null) {
                return null;
            }
            // 【前置】只处理**对方**撤回的消息。
            //   自己撤回自己发的消息也会产生 p==36 的撤回行，
            //   不过滤的话会把不相干的消息显示成被撤回的原文。
            if (!isFromPeer(msg)) {
                android.util.Log.d(TAG, "recall skip (not from peer): self="
                        + selfUid() + " sender=" + getField(msg, "c"));
                return null;
            }
            android.util.Log.d(TAG, "recall lookup: seq=" + seqOf(msg)
                    + " thread=" + threadIdOf(msg) + " self=" + selfUid());
            String key = originalKeyOf(msg);
            // 1) 撤回瞬间原文还在消息对象里
            String orig = originalTextOf(msg);
            if (orig != null) {
                return orig;
            }
            // 2) 进程内缓存
            orig = getOriginal(key);
            if (orig != null) {
                return orig;
            }
            // 3) Zalo 自己的会话库（rowid-1 精确查，且必须是对方发的）
            orig = readOriginalBySeq(threadIdOf(msg), seqOf(msg));
            if (orig != null) {
                return orig;
            }
            // 4) 兜底：按 cliMsgId 查自己的库
            orig = readOriginalFromZaloDb(threadIdOf(msg), cliOf(msg));
            if (orig != null) {
                return orig;
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 这条消息是不是**对方**发的（不是我发的）。
     *
     * 【为什么要这个判断】
     *   「自己撤回自己发的消息」也会产生一条 p==36 的撤回行。
     *   如果不区分，就会把**自己**那条正常消息当成被撤回的原文显示出来
     *   （实测主号侧 rowid=8 的撤回行，其 rowid-1 正是自己发的「你的意思是？」）。
     *
     *   判据用 ry3.c（发送者 uid）：等于我自己的 uid 就是我发的。
     *
     * @param msg 消息对象
     * @return true=对方发的；false=自己发的或取不到（取不到时按「不是对方」处理，不显示）
     */
    static boolean isFromPeer(Object msg) {
        try {
            if (msg == null) {
                return false;
            }
            String self = selfUid();
            if (self == null || self.length() == 0) {
                return false;
            }
            String sender = (String) getField(msg, "c");
            if (sender == null || sender.length() == 0) {
                return false;
            }
            return !self.equals(sender);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 启动自检：验证「按 rowid-1 取被撤回原文」这条路在真机上真的能取到。
     *
     * 【为什么需要自检】
     *   这条路依赖几个前提：
     *     1) selfUid() 能取到登录账号 uid（否则拼不出库路径）
     *     2) Zalo 进程能打开自己的会话库（权限）
     *     3) 库里被撤回消息的原文行还在（MsgContent 完整保留）
     *   任何一个不成立，功能都会静默失效。
     *   所以启动后主动跑一次，把结果打到 logcat，便于确认。
     */
    static void selfCheck() {
        try {
            String self = selfUid();
            android.util.Log.i(TAG, "recall selfcheck: selfUid=" + self);
            if (self == null || self.length() == 0) {
                android.util.Log.w(TAG, "recall selfcheck: FAIL selfUid empty");
                return;
            }
            // 列出会话库目录里自己的 uid 目录，确认路径拼接对
            java.io.File dir = new java.io.File(
                    "/data/data/com.zing.zalo/databases/" + self);
            android.util.Log.i(TAG, "recall selfcheck: dir=" + dir
                    + " exists=" + dir.exists());
            if (!dir.exists()) {
                android.util.Log.w(TAG, "recall selfcheck: FAIL dir missing");
                return;
            }
            // 扫一遍自己的会话库，找 p=36 的撤回行，按 rowid-1 取原文，统计命中
            java.io.File[] kids = dir.listFiles();
            int threads = 0;
            int recallRows = 0;
            int hit = 0;
            if (kids != null) {
                for (int i = 0; i < kids.length; i++) {
                    if (!kids[i].isFile()) {
                        continue;
                    }
                    String name = kids[i].getName();
                    if (!name.endsWith(".db") || name.contains("_ext")) {
                        continue;
                    }
                    threads++;
                    android.database.sqlite.SQLiteDatabase db = null;
                    android.database.Cursor c = null;
                    try {
                        db = android.database.sqlite.SQLiteDatabase.openDatabase(
                                kids[i].getAbsolutePath(), null,
                                android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
                        c = db.rawQuery(
                                "SELECT rowid FROM ChatContent WHERE MsgType = 36", null);
                        while (c != null && c.moveToNext()) {
                            recallRows++;
                            String got = readOriginalBySeq(
                                    name.substring(0, name.length() - 3), c.getInt(0));
                            if (got != null) {
                                hit++;
                            }
                        }
                    } catch (Throwable t) {
                        android.util.Log.w(TAG, "recall selfcheck: thread " + name
                                + " read fail: " + t);
                    } finally {
                        if (c != null) {
                            try {
                                c.close();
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
                }
            }
            android.util.Log.i(TAG, "recall selfcheck: threads=" + threads
                    + " recallRows=" + recallRows + " originalHits=" + hit);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "recall selfcheck: fail " + t);
        }
    }

    /** 诊断：e-1 那条的 key。 */
    static String prevKeyOf(Object msg) {
        /* 诊断用，已停用 */
        return null;
    }

    /** 诊断：自己的 key。 */
    static String selfKeyOf(Object msg) {
        /* 诊断用，已停用 */
        return null;
    }

    /** 取会话对方 uid（MessageId.c）。 */
    private static String threadIdOf(Object msg) {
        try {
            Object mid = getField(msg, "b");
            Object c = getField(mid, "c");
            return c == null ? null : String.valueOf(c);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 取消息唯一 id（MessageId.a = cliMsgId）。 */
    private static String cliOf(Object msg) {
        try {
            Object mid = getField(msg, "b");
            Object a = getField(mid, "a");
            return a == null ? null : String.valueOf(a);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 取消息唯一 id（MessageId.a = cliMsgId），存档与撤回回查都用它。 */
    static String cliMsgIdOf(Object msg) {
        try {
            Object mid = getField(msg, "b");
            Object v = getField(mid, "a");
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 取撤回消息的原文。
     *
     * 优先用消息对象里还在的原文（ry3.f / ry3.u3）——
     * 【实测】撤回瞬间 Zalo 只是把 p 从 0 改成 36，原文还在进程里；
     * 但重新打开会话时原文已被清空（落库后 f 变空），这时只能靠存档：
     * 存档里按 cliMsgId 存了消息到达时的原文，撤回后按同一个 cliMsgId 精确回查。
     */
    static String originalTextOf(Object msg) {
        try {
            String f = (String) getField(msg, "f");
            if (f != null && f.trim().length() > 0) {
                return f;
            }
            String u3 = (String) getField(msg, "u3");
            if (u3 != null && u3.trim().length() > 0) {
                return u3;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 【临时诊断】找会话消息仓库：lp4.f (low3) 里应该有消息列表。
     * 消息「进入内存」的入口在那里 —— 存档必须在那儿做，
     * 因为撤回后 Zalo 会把原文清空，等到渲染就晚了。
     */
    static void probeConversation(Object lp4) {
        try { /* 诊断用，已停用 */ } catch (Throwable t) {
            android.util.Log.w(TAG, "probeConversation fail: " + t);
        }
    }

    /**
     * 从存档回查原文（原文已被 Zalo 清空时用）。
     *
     * 【配对键（实测）】
     *   存档主键 msgId = threadId + "|" + cliMsgId
     *     threadId = 会话对方 uid（MessageId.c）
     *     cliMsgId = 消息唯一 id（MessageId.a）
     *
     *   Zalo 撤回时是**把同一条消息**的 p 从 0 改成 36，**cliMsgId 不变**，
     *   所以撤回消息的 key 与它撤回前存档的 key 完全一致 —— 精确命中，无需猜测。
     */
    static String originalFromArchive(Object row, Object msg) {
        try {
            String key = archiveKeyOf(msg);
            if (key == null || key.length() == 0) {
                return null;
            }
            android.content.Context ctx = null;
            if (row instanceof android.view.View) {
                ctx = ((android.view.View) row).getContext();
            }
            if (ctx == null) {
                ctx = HostContext.get();
            }
            if (ctx == null) {
                return null;
            }
            return MessageArchive.readByKey(ctx, key);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 向模块进程请求原文（存档库在模块进程，Zalo 进程读不到）。
     * 收到回复后由 applyRestored 填进行对象并重绑刷新。
     */
    static void requestOriginal(final Object row, final String key) {
        try {
            android.content.Context ctx = null;
            if (row instanceof android.view.View) {
                ctx = ((android.view.View) row).getContext();
            }
            if (ctx == null) {
                ctx = HostContext.get();
            }
            if (ctx == null) {
                return;
            }
            WAITING_ARCHIVE.put(key, row);
            android.content.Intent req = new android.content.Intent(
                    ArchiveReceiver.ACTION_REQ_RESTORE);
            req.setClassName("com.zalocn", "com.zalocn.ArchiveReceiver");
            req.putExtra("msgId", key);
            req.putExtra("replyTo", "com.zing.zalo");
            ctx.sendBroadcast(req);
            android.util.Log.i(TAG, "recall request original: key=" + key);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "requestOriginal fail: " + t);
        }
    }

    /** 待回填：存档主键 -> 撤回行对象。 */
    private static final Map<String, Object> WAITING_ARCHIVE =
            new ConcurrentHashMap<String, Object>();

    /** 收到模块进程回传的原文：填进行对象并重绑刷新。 */
    static void applyRestored(String key, String content) {
        try {
            putOriginal(key, content);
            android.util.Log.i(TAG, "recall restored: key=" + key + " len=" + content.length());
            // 重绑这一行：重绑时 B2() 会从缓存取到原文，界面就更新了。
            Object row = WAITING_ARCHIVE.get(key);
            if (row != null) {
                rebindRow(row);
            } else {
                // 找不到行 -> 让所有撤回提示行都重绑一次
                rebindAllRecallRows();
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "applyRestored fail: " + t);
        }
    }

    /** 所有等待回填的撤回行都重绑一次。 */
    private static void rebindAllRecallRows() {
        try {
            for (Object row : WAITING_ARCHIVE.values()) {
                rebindRow(row);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 把原文写进行对象的 n7（追加到撤回提示后面）。 */
    private static void applyText(Object row, String original) {
        try {
            // 同样要确认这一行是撤回提示行，别把普通消息改了
            if (!isRecalledPrompt(getField(row, "i"))) {
                return;
            }
            String n7 = (String) getField(row, "n7");
            if (n7 == null || n7.length() == 0) {
                return;
            }
            if (n7.contains(original)) {
                return;      // 已经填过了
            }
            // n7 现在就是原文本身 -> 换成「消息被撤回\n原文」
            setField(row, "n7", RECALL_LABEL + "\n" + original);
            colorizeOriginal(row);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "applyText fail: " + t);
        }
    }

    /**
     * 重新构建这一行的文本布局。
     *
     * 【为什么不能靠 a2()】
     *   Zalo 的 a2(false) 会判断「这条消息没变化」从而跳过 I2()/i2()，
     *   所以重绑后布局还是旧的（实测：rebind 执行了但界面不动）。
     *   这里直接调 i2(msg, dx3, bubbleMaxWidth) —— 它会重建 StaticLayout(A7)。
     */
    private static void rebindRow(Object row) {
        try {
            if (!(row instanceof android.view.View)) {
                return;
            }
            android.view.View v = (android.view.View) row;
            v.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        Object msg = getField(v, "i");
                        if (msg == null) {
                            return;
                        }
                        String key = originalKeyOf(msg);
                        String orig = getOriginal(key);
                        if (orig == null) {
                            return;
                        }
                        String n7 = (String) getField(v, "n7");
                        if (n7 == null || n7.length() == 0) {
                            return;
                        }
                        if (!n7.contains(orig)) {
                            // 把原文补到主文本里（Zalo 排版用的就是这个 n7）
                            setField(v, "n7", n7 + "\n" + orig);
                            android.util.Log.i(TAG, "recall n7 updated");
                            // 让 Zalo 按新文本重建 A7（宽度/换行/字号与正常消息一致）
                            rebuildTextLayout(v, msg);
                        }
                        // 用 Zalo 已排好的布局参数重建带颜色的 A7（宽度/字体一致）
                        colorizeOriginal(v);
                        // [诊断] 看气泡高度相关字段的实际值
                        android.util.Log.i(TAG, "SIZE n=" + intOf(getField(v, "n"))
                                + " D7=" + intOf(getField(v, "D7"))
                                + " C7=" + intOf(getField(v, "C7"))
                                + " A7h=" + (getField(v, "A7") instanceof android.text.Layout
                                        ? ((android.text.Layout) getField(v, "A7")).getHeight() : -1)
                                + " n7len=" + (getField(v, "n7") == null ? -1
                                        : ((String) getField(v, "n7")).length()));
                        // 让气泡重新测量
                        java.lang.reflect.Method b1 = findMethod(v.getClass(), "B1", new Class<?>[0]);
                        if (b1 != null) {
                            b1.invoke(v);
                        }
                        java.lang.reflect.Method i1 = findMethod(v.getClass(), "I1", new Class<?>[0]);
                        if (i1 != null) {
                            i1.invoke(v);
                        }
                        v.requestLayout();
                        v.invalidate();
                        android.util.Log.i(TAG, "recall row rebound");
                    } catch (Throwable t) {
                        android.util.Log.w(TAG, "rebindRow fail: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            android.util.Log.w(TAG, "rebindRow fail: " + t);
        }
    }

    /**
     * 让 **Zalo 自己**重建这一行的文本布局。
     *
     * 【为什么必须走 Zalo 的 i2()，不能自己造 StaticLayout】
     *   自己造的话，气泡的宽/高（D7/C7）、背景、边框、字号全是手搓的，
     *   结果就是「文字溢出气泡」「边框不对」「字体和正常消息不一致」。
     *   i2() 会调 z2() -> y2() -> X2()，把 n7 排成 StaticLayout，
     *   并把正确的宽度(C7)、高度(D7) 写回行对象 —— 气泡自然就贴合了。
     *
     *   i2() 开头有 `if (i8 != null) skip z2()` 的缓存判断，
     *   所以必须先清掉 i8 才会真正重排。
     */
    private static void rebuildLayout(Object row, Object msg) {
        try {
            Object dx3 = getField(row, "j");
            // 【用 Zalo 自己的重排入口】
            //   ChatRow.p2(msg, dx3) 内部会走 b2() -> f2() -> I2() -> z2() -> i2()，
            //   按 n7 的新文本重建 StaticLayout(A7)，并更新气泡尺寸字段。
            //   自己造 StaticLayout 的话宽高/背景/边框/字体全是手搓的，
            //   结果就是文字溢出气泡、边框不对、字体不一致。
            java.lang.reflect.Method p2 = findMethod(row.getClass(), "p2",
                    new Class<?>[]{msg.getClass(), CLASS_DX3});
            if (p2 != null) {
                p2.invoke(row, msg, dx3);
                android.util.Log.d(TAG, "recall p2 ok");
            } else {
                android.util.Log.d(TAG, "recall p2 missing");
            }
            // 清掉布局缓存，强制 z2() 按新文本重排
            setField(row, "i8", null);
            java.lang.reflect.Method i2 = findI2(row.getClass(), msg.getClass());
            if (i2 != null) {
                int width = 0;
                try {
                    java.lang.reflect.Method gw = row.getClass().getMethod("getBubbleMaxWidth");
                    width = ((Number) gw.invoke(row)).intValue();
                } catch (Throwable ignored) {
                }
                if (width <= 0 && row instanceof android.view.View) {
                    width = ((android.view.View) row).getWidth();
                }
                i2.invoke(row, msg, dx3, Integer.valueOf(width));
            }
            // B1() 重算气泡边距，I1() 刷新
            java.lang.reflect.Method b1 = findMethod(row.getClass(), "B1", new Class<?>[0]);
            if (b1 != null) {
                b1.invoke(row);
            }
            java.lang.reflect.Method i1 = findMethod(row.getClass(), "I1", new Class<?>[0]);
            if (i1 != null) {
                i1.invoke(row);
            }
            // 气泡尺寸变了 -> 让 View 重新测量
            if (row instanceof android.view.View) {
                try {
                    ((android.view.View) row).requestLayout();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "rebuildLayout fail: " + t);
        }
    }

    /** 找 i2(Lry3;Ldx3;I)。 */
    private static java.lang.reflect.Method findI2(Class<?> rowCls, Class<?> msgCls) {
        if (CLASS_DX3 == null) {
            return null;
        }
        return findMethod(rowCls, "i2", new Class<?>[]{msgCls, CLASS_DX3, int.class});
    }

    /**
     * 让 Zalo 按新的 n7 重建文本布局（i2）。
     *
     * i2() -> z2() -> y2() -> X2() 会按 n7 生成 StaticLayout(A7)，
     * 并把气泡宽高(C7/D7)写回行对象 —— 这样气泡尺寸就跟着文字走了，
     * 不会出现文字溢出气泡。
     */
    private static void rebuildTextLayout(Object row, Object msg) {
        try {
            Object dx3 = getField(row, "j");
            java.lang.reflect.Method i2 = findI2(row.getClass(), msg.getClass());
            if (i2 == null) {
                return;
            }
            int width = 0;
            try {
                java.lang.reflect.Method gw = row.getClass().getMethod("getBubbleMaxWidth");
                width = ((Number) gw.invoke(row)).intValue();
            } catch (Throwable ignored) {
            }
            if (width <= 0 && row instanceof android.view.View) {
                width = ((android.view.View) row).getWidth();
            }
            if (width <= 0) {
                return;
            }
            // 清掉布局缓存，强制 z2() 用新文本重排
            setField(row, "i8", null);
            i2.invoke(row, msg, dx3, Integer.valueOf(width));
        } catch (Throwable t) {
            android.util.Log.w(TAG, "rebuildTextLayout fail: " + t);
        }
    }

    /** 按名字找方法（沿继承链）。 */
    private static java.lang.reflect.Method findMethod(Class<?> cls, String name,
                                                      Class<?>[] types) {
        Class<?> c = cls;
        while (c != null) {
            try {
                java.lang.reflect.Method m = c.getDeclaredMethod(name, types);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException e) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    /** dx3 类。 */
    private static volatile Class<?> CLASS_DX3;

    /** 兼容旧调用点：dx3 类。 */
    static void setDx3Class(Class<?> c) {
        CLASS_DX3 = c;
    }

    /** 消息是否撤回提示行（MsgType=36）。 */
    static boolean isRecalledMessage(Object msg) {
        if (msg == null) {
            return false;
        }
        return intOf(getField(msg, "p")) == MSG_TYPE_RECALLED;
    }

    /** 取消息的会话内序号（ry3.e，等于会话库里的 rowid）。 */
    static int seqOf(Object msg) {
        if (msg == null) {
            return -1;
        }
        return intOf(getField(msg, "e"));
    }

    /** 这一行是不是撤回气泡。 */
    static boolean isRecallRow(Object row) {
        if (row == null) {
            return false;
        }
        try {
            return isRecalledPrompt(getField(row, "i"));
        } catch (Throwable t) {
            return false;
        }
    }

    /** 兼容旧调用点：已有撤回原文。 */
    static boolean hasOriginal(Object msg) {
        return isRecalledOriginal(msg);
    }

    /** 兼容旧调用点：消息渲染时登记。 */
    static void onMessage(Object row, Object msg) {
        try {
            rememberCli(msg);
        } catch (Throwable ignored) {
        }
    }

    /** 兼容旧调用点：行绑定完成。 */
    static void onRowBound(Object row) {
    }

    private static String strOf(Object v) {
        if (v == null) { /* 诊断用，已停用 */ }
        if (v instanceof String) {
            String s = (String) v;
            return "\"" + (s.length() > 40 ? s.substring(0, 40) : s) + "\"";
        }
        return String.valueOf(v);
    }

    // ---- 反射小工具（沿继承链找字段）----

    static Object getField(Object o, String name) {
        try {
            Class<?> c = o.getClass();
            while (c != null) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return f.get(o);
                } catch (NoSuchFieldException e) {
                    c = c.getSuperclass();
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    static void setField(Object o, String name, Object value) {
        try {
            Class<?> c = o.getClass();
            while (c != null) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    f.set(o, value);
                    return;
                } catch (NoSuchFieldException e) {
                    c = c.getSuperclass();
                }
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "setField " + name + " fail: " + t);
        }
    }

    private static int intOf(Object v) {
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        return 0;
    }

    /**
     * 确保撤回提示行显示「消息被撤回 + 淡黄原文」。
     *
     * 在 i2() 之后调用（A7/E7 已定稿）。
     * 不在这里改 n7 —— 气泡尺寸是 onMeasure 时按文本算的，
     * 事后改文本会导致文字溢出气泡。
     * 正确做法是让 B2() 第一次就返回「消息被撤回\n原文」，
     * Zalo 自己一次排版到位；这里只负责确保原文可用。
     */
    static void ensureRecallText(Object row) {
        if (!enabledNow() || row == null) {
            return;
        }
        try {
            Object msg = getField(row, "i");
            // 只处理撤回提示行（p==36），普通消息行完全不动。
            if (!isRecalledPrompt(msg)) {
                return;
            }
            String key = originalKeyOf(msg);
            String orig = getOriginal(key);
            if (orig == null) {
                orig = originalTextOf(msg);   // 撤回瞬间原文还在消息对象里
            }
            if (orig == null) {
                // 撤回发生时原文已被 Zalo 从消息对象里清掉，
                // 但它可能还在 Zalo 自己的会话库里（撤回动作是后到的）。
                // 直接去库里捞 —— 这是不依赖渲染时机的唯一可靠路径。
                //
                // 【2026-12-10 修正】原来只按 cliMsgId 查自己的 cliMsgId ——
                //   撤回事件行的 cliMsgId 和被撤回消息的**不是同一个**，
                //   查自己的必然查不到，等于永远拿不到原文。
                //   正确做法：撤回行的 rowid = 被撤回消息的 rowid + 1，
                //   按 rowid-1 查 MsgType=0 的那一行。
                orig = readOriginalBySeq(threadIdOf(msg), seqOf(msg));
            }
            if (orig == null) {
                // 兜底：万一库结构变了，再按 cliMsgId 试一次。
                orig = readOriginalFromZaloDb(threadIdOf(msg), cliOf(msg));
            }
            if (orig == null) {
                // e-1 那条原消息可能还没渲染（列表自上而下），
                // 这时先登记「等它」，等 rememberCli 里补上 cliMsgId 再来要原文。
                Object prev = getField(msg, "b");
                Object c = getField(prev, "c");
                int seq = intOf(getField(msg, "e"));
                if (c != null && seq > 1) {
                    WAITING_PREV.put(String.valueOf(c) + "#" + (seq - 1), row);
                }
                askArchive(row, msg, key);     // 同时向模块进程（存档库）要
                return;
            }
            String n7 = (String) getField(row, "n7");
            if (n7 != null && n7.indexOf('\n') >= 0) {
                colorizeOriginal(row);   // 已经含原文 -> 只着色
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "ensureRecallText fail: " + t);
        }
    }

    /** 记录这一行是撤回行（着色时用）。 */
    static void markRecalledRow(Object row) {
        if (row == null) {
            return;
        }
        try {
            Object msg = getField(row, "i");
            if (msg != null) {
                ROW_SEQ.put(row, Integer.valueOf(intOf(getField(msg, "e"))));
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把撤回提示行里的「原文」那一段染成淡黄色。
     *
     * 绘制链路：ChatRowHasCaption.p() 用 A7(StaticLayout) 画文本。
     * StaticLayout 的文本里带 ForegroundColorSpan 时，span 的颜色优先于 paint 颜色，
     * 所以「消息被撤回」保持原色、下面那行原文变淡黄。
     *
     * 宽度/对齐/paint 全部沿用 Zalo 排好的 A7 —— 这样字体、行距、气泡尺寸
     * 都跟正常消息一致，只多了原文那行的颜色。
     */
    static void colorizeOriginal(Object row) {
        if (!enabledNow() || row == null) {
            return;
        }
        try {
            Object msg = getField(row, "i");
            // 只给撤回提示行（p==36）上色，普通消息行绝不碰。
            if (!isRecalledPrompt(msg)) {
                return;
            }
            String n7 = (String) getField(row, "n7");
            if (n7 == null || n7.indexOf('\n') < 0) {
                return;     // 没有第二行（原文还没拼上）
            }
            Object a7o = getField(row, "A7");
            if (!(a7o instanceof android.text.StaticLayout)) {
                return;
            }
            android.text.StaticLayout old = (android.text.StaticLayout) a7o;
            // 文本用行上的 n7（已含「消息被撤回\n原文」），
            // 宽度/对齐/paint 沿用 Zalo 排好的 A7 —— 字体、行距与正常消息一致。
            CharSequence newText = n7;
            if (newText == null || newText.length() == 0) {
                return;
            }
            int start = -1;
            for (int i = 0; i < newText.length(); i++) {
                if (newText.charAt(i) == '\n') {
                    start = i + 1;
                    break;
                }
            }
            if (start < 0 || start >= newText.length()) {
                return;
            }
            android.text.SpannableString ss = new android.text.SpannableString(newText);
            ss.setSpan(new android.text.style.ForegroundColorSpan(originalColor),
                    start, newText.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            android.text.StaticLayout nl = rebuildLayout(ss, old, old.getWidth());
            if (nl == null) {
                return;
            }
            setField(row, "A7", nl);
            setField(row, "E7", ss);
            // 【关键】气泡尺寸字段必须同步更新，否则文字会溢出气泡。
            //   i2() 里 C7 = ji4.a（宽）、D7 = ji4.b（高），
            //   而 ji4 的宽高来自 Zalo 排版出来的 qj4.c(StaticLayout) 的尺寸。
            //   我们把 A7 换成含原文的两行版本后，D7 仍是旧的一行高度，
            //   气泡就按旧高度画 -> 文字溢出。
            //   这里把 D7 更新为新 A7 的高度，C7 更新为新 A7 的宽度。
            setField(row, "D7", Integer.valueOf(nl.getHeight()));
            setField(row, "C7", Integer.valueOf(nl.getWidth()));
            android.util.Log.d(TAG, "recall original colored: h=" + nl.getHeight()
                    + " w=" + nl.getWidth());
        } catch (Throwable t) {
            android.util.Log.w(TAG, "colorizeOriginal fail: " + t);
        }
    }

    /**
     * 用带 span 的文本重建 StaticLayout（沿用旧布局的宽度/对齐/paint/行距）。
     * 编译期 android.jar 太老，Builder 与部分 getter 都没有，全用反射调。
     */
    private static android.text.StaticLayout rebuildLayout(
            CharSequence text, android.text.StaticLayout old, int width) {
        try {
            if (width <= 0) {
                width = old.getWidth();
            }
            if (width <= 0) {
                return null;
            }
            android.text.TextPaint paint =
                    (android.text.TextPaint) old.getClass().getMethod("getPaint").invoke(old);
            android.text.Layout.Alignment align =
                    (android.text.Layout.Alignment) old.getClass().getMethod("getAlignment").invoke(old);
            float spacing = 0f;
            boolean pad = true;
            try {
                Object v = old.getClass().getMethod("getLineSpacing").invoke(old);
                if (v instanceof Float) {
                    spacing = ((Float) v).floatValue();
                }
            } catch (Throwable ignored) {
            }
            try {
                Object v = old.getClass().getMethod("getIncludePad").invoke(old);
                if (v instanceof Boolean) {
                    pad = ((Boolean) v).booleanValue();
                }
            } catch (Throwable ignored) {
            }
            Class<?> builderCls = Class.forName("android.text.StaticLayout$Builder");
            java.lang.reflect.Method obtain = builderCls.getMethod("obtain",
                    CharSequence.class, int.class, int.class,
                    android.text.TextPaint.class, int.class);
            Object builder = obtain.invoke(null, text, Integer.valueOf(0),
                    Integer.valueOf(text.length()), paint, Integer.valueOf(width));
            try {
                builderCls.getMethod("setAlignment", android.text.Layout.Alignment.class)
                        .invoke(builder, align);
            } catch (Throwable ignored) {
            }
            try {
                builderCls.getMethod("setLineSpacing", float.class, float.class)
                        .invoke(builder, Float.valueOf(spacing), Float.valueOf(1f));
            } catch (Throwable ignored) {
            }
            try {
                builderCls.getMethod("setIncludePad", boolean.class)
                        .invoke(builder, Boolean.valueOf(pad));
            } catch (Throwable ignored) {
            }
            Object layout = builderCls.getMethod("build").invoke(builder);
            return layout instanceof android.text.StaticLayout
                    ? (android.text.StaticLayout) layout : null;
        } catch (Throwable t) {
            android.util.Log.w(TAG, "rebuildLayout(sp) fail: " + t);
            return null;
        }
    }
}
