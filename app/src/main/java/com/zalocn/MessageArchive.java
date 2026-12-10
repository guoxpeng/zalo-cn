package com.zalocn;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 消息存档：把收到的消息原文存进模块自己的数据库，
 * 这样对方撤回后（Zalo 已把 MsgContent 清空）本地仍能看到原文。
 *
 * 【为什么必须在撤回前存 —— 实测证据】
 *   Zalo 撤回时**直接清空原文**，不是留个标记：
 *     撤回前: MsgStatus=3    MsgType=0   MsgContent='原文...'
 *     撤回后: MsgStatus=-128 MsgType=36 MsgContent=''
 *   MsgType 36 = 0x24 = 撤回标记。
 *   所以事后从 Zalo 库里捞不回来，必须在渲染那一刻就存。
 *
 * 【为什么存在模块自己的目录】
 *   /data/data/com.zalocn/databases/archive.db，不在 Zalo 数据目录里：
 *     · 清 Zalo 数据、卸载重装 Zalo 都不影响存档
 *     · 只有清模块数据才会丢（可自行备份到 sdcard）
 *   另外 Zalo 只有 READ_MEDIA_* 权限、没有写外部存储权限，
 *   也不可能让它往 sdcard 写。
 *
 * 【性能：绝不阻塞 UI —— 这是血的教训】
 *   hook 侧只做一次非阻塞入队，落盘在后台单线程做。
 *   ⚠ 绝不能在这里用「同步跨进程 + wait」：
 *     之前 Zalo 连续 5 次 ANR 就是 HostConfigBridge 在 UI 线程
 *     sendOrderedBroadcast + lock.wait(900) 造成的。
 *
 * 【与 WXFY 的关系】
 *   本类 ZALOCN 专有（WXFY 是输入法，没有会话消息可存）。
 */
public final class MessageArchive {

    private static final String TAG = "ZALO-ZH";
    private static final String DB_NAME = "archive.db";
    private static final int DB_VERSION = 4;

    /**
     * 存档开关独立存放，不塞进翻译配置（TranslateConfig）——
     * 它是独立功能，不该和 API 地址/密钥那些混在一起。
     * 键名：zalocn_archive.xml 里的 enabled，默认开。
     */
    private static final String PREFS = "zalocn_archive";

    private MessageArchive() {
    }

    // ---------- 后台写队列 ----------

    private static volatile ThreadPoolExecutor worker;

    private static ThreadPoolExecutor worker() {
        if (worker == null) {
            synchronized (MessageArchive.class) {
                if (worker == null) {
                    worker = new ThreadPoolExecutor(1, 1, 10L, TimeUnit.SECONDS,
                            new LinkedBlockingQueue<Runnable>(1024),
                            new ThreadFactoryImpl(),
                            // 队列满时丢最旧的：宁可漏存，也不能拖慢消息渲染
                            new ThreadPoolExecutor.DiscardOldestPolicy());
                }
            }
        }
        return worker;
    }

    private static final class ThreadFactoryImpl implements ThreadFactory {
        private final AtomicInteger seq = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "zalocn-archive-" + seq.getAndIncrement());
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);   // 比 UI 线程低一档
            return t;
        }
    }

    // ---------- 数据库 ----------

    private static volatile DBHelper helper;

    private static DBHelper helper(Context ctx) {
        if (helper == null) {
            synchronized (MessageArchive.class) {
                if (helper == null) {
                    helper = new DBHelper(ctx.getApplicationContext());
                }
            }
        }
        return helper;
    }

    private static final class DBHelper extends SQLiteOpenHelper {
        DBHelper(Context ctx) {
            super(ctx, DB_NAME, null, DB_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS messages ("
                    + "msgId TEXT PRIMARY KEY, "
                    + "threadId TEXT, "
                    + "threadName TEXT DEFAULT '', "      // 跟谁聊的（会话显示名）
                    + "sender TEXT, "
                    + "senderName TEXT DEFAULT '', "      // 谁发的（发送者显示名）
                    + "content TEXT, "
                    + "timestamp INTEGER, "
                    + "archivedAt INTEGER, "
                    + "seq INTEGER DEFAULT -1, "         // 会话内序号
                    + "cliMsgId TEXT DEFAULT '', "       // 消息唯一 id（撤回后精确回查原文）
                    + "recalled INTEGER DEFAULT 0)");     // 1=已被撤回
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_thread "
                    + "ON messages(threadId, timestamp)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_cli "
                    + "ON messages(cliMsgId)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_seq "
                    + "ON messages(threadId, seq)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            // v1 -> v2：加会话名/发送者名/撤回标记三列（只加不删，数据不丢）
            if (oldVersion < 2) {
                try {
                    db.execSQL("ALTER TABLE messages ADD COLUMN threadName TEXT DEFAULT ''");
                } catch (Throwable ignored) {
                }
                try {
                    db.execSQL("ALTER TABLE messages ADD COLUMN senderName TEXT DEFAULT ''");
                } catch (Throwable ignored) {
                }
                try {
                    db.execSQL("ALTER TABLE messages ADD COLUMN recalled INTEGER DEFAULT 0");
                } catch (Throwable ignored) {
                }
            }
            // v3：加 seq（会话内序号）
            if (oldVersion < 3) {
                try {
                    db.execSQL("ALTER TABLE messages ADD COLUMN seq INTEGER DEFAULT -1");
                } catch (Throwable ignored) {
                }
                try {
                    db.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_seq "
                            + "ON messages(threadId, seq)");
                } catch (Throwable ignored) {
                }
            }
            // v4：加 cliMsgId —— 撤回后 Zalo 会清掉原文（落库后 f 变空），
            // 只有靠消息唯一 id 才能把「撤回的那条」和「之前存档的原文」对上。
            if (oldVersion < 4) {
                try {
                    db.execSQL("ALTER TABLE messages ADD COLUMN cliMsgId TEXT DEFAULT ''");
                } catch (Throwable ignored) {
                }
                try {
                    db.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_cli "
                            + "ON messages(cliMsgId)");
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ---------- 对外接口 ----------

    /**
     * 存一条消息（hook 侧调用，**非阻塞**，立即返回）。
     *
     * @param threadId  会话 id（对应 Zalo 的会话库文件名）
     * @param sender    发送者 uid
     * @param msgId     消息 id（去重主键）
     * @param content   消息原文
     * @param timestamp 消息时间戳（毫秒）
     */
    public static void save(final Context ctx, final String threadId, final String threadName,
                            final String sender, final String msgId, final String content,
                            final long timestamp) {
        save(ctx, threadId, threadName, sender, msgId, content, timestamp, -1, "");
    }

    /** 存一条消息，并记录会话内序号与消息唯一 id。 */
    public static void save(final Context ctx, final String threadId, final String threadName,
                            final String sender, final String msgId, final String content,
                            final long timestamp, final int seq) {
        save(ctx, threadId, threadName, sender, msgId, content, timestamp, seq, "");
    }

    /** 存一条消息，并记录会话内序号与消息唯一 id（撤回回查用）。 */
    public static void save(final Context ctx, final String threadId, final String threadName,
                            final String sender, final String msgId, final String content,
                            final long timestamp, final int seq, final String cliMsgId) {
        if (ctx == null || msgId == null || msgId.length() == 0) {
            return;
        }
        // 设置页的「撤回信息抓取」开关：关了就整条链路都不存
        // （渲染通道和通知通道都经过这里，单点控制）
        if (!isEnabled(ctx)) {
            return;
        }
        // 空内容不存：撤回后重新渲染时 Zalo 给的是空串，存进去只会污染存档
        if (content == null || content.trim().length() == 0) {
            return;
        }
        try {
            final Context app = ctx.getApplicationContext();
            if (app == null) {
                return;
            }
            worker().execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        insert(app, threadId, threadName, sender, msgId, content, timestamp, seq,
                                cliMsgId);
                    } catch (Throwable t) {
                        Log.w(TAG, "archive save fail: " + t);
                    }
                }
            });
        } catch (RejectedExecutionException t) {
            // 队列满被拒绝：不能影响消息渲染，直接丢弃这条
            Log.w(TAG, "archive queue full, dropped: " + msgId);
        } catch (Throwable t) {
            Log.w(TAG, "archive enqueue fail: " + t);
        }
    }

    private static void insert(Context ctx, String threadId, String threadName, String sender,
                               String msgId, String content, long timestamp, int seq,
                               String cliMsgId) {
        SQLiteDatabase db = null;
        try {
            db = helper(ctx).getWritableDatabase();
            ContentValues v = new ContentValues();
            v.put("msgId", msgId);
            v.put("threadId", threadId == null ? "" : threadId);
            // 会话显示名：渲染通道由 Zalo 进程查 new_messages_2 得到；
            // 通知通道直接取通知标题。都拿不到就存空串（显示时回退到 uid）。
            v.put("threadName", threadName == null ? "" : threadName);
            v.put("sender", sender == null ? "" : sender);
            v.put("content", content);
            v.put("timestamp", timestamp);
            v.put("archivedAt", System.currentTimeMillis());
            v.put("seq", seq);
            v.put("cliMsgId", cliMsgId == null ? "" : cliMsgId);
            // 幂等：同 msgId 只存一条（消息重新渲染不会重复入库）
            db.insertWithOnConflict("messages", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        } catch (Throwable t) {
            Log.w(TAG, "archive insert fail: " + t);
        }
    }

    /**
     * 读回存档条数（自检用）。
     * 返回 -1 表示读取失败。
     */
    public static int count(Context ctx) {
        if (ctx == null) {
            return -1;
        }
        SQLiteDatabase db = null;
        Cursor c = null;
        try {
            db = helper(ctx).getReadableDatabase();
            c = db.rawQuery("SELECT COUNT(*) FROM messages", null);
            if (c != null && c.moveToFirst()) {
                return c.getInt(0);
            }
        } catch (Throwable t) {
            Log.w(TAG, "archive count fail: " + t);
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return -1;
    }

    /**
     * 按存档 key 查单条原文（跨进程回填用）。
     *
     * 背景：撤回后 Zalo 渲染时，进程内的 origTexts 缓存可能没有这条
     * （用户没打开过会话 / 进程重启过），此时必须回到存档库取。
     * 存档库在模块私有目录，Zalo 进程读不了，所以走广播一来一回。
     *
     * @return 原文；查不到返回 null
     */
    /**
     * 按会话内序号读原文（撤回配对用）。
     * 被撤回的消息是撤回消息的前一条（序号 -1）。
     */
    public static String readBySeq(Context ctx, String threadId, int seq) {
        if (ctx == null || threadId == null || seq <= 0) {
            return null;
        }
        try {
            SQLiteDatabase db = helper(ctx).getReadableDatabase();
            Cursor c = db.rawQuery(
                    "SELECT content FROM messages WHERE threadId = ? AND seq = ? LIMIT 1",
                    new String[]{threadId, String.valueOf(seq)});
            try {
                if (c.moveToFirst()) {
                    String v = c.getString(0);
                    return (v == null || v.trim().length() == 0) ? null : v;
                }
            } finally {
                c.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "archive readBySeq fail: " + t);
        }
        return null;
    }

    /**
     * 按消息唯一 id 读原文。
     * 撤回后 Zalo 会把原文清空（落库后 f 变空、MsgType 变 36），
     * 只有靠存档里事先存下的 cliMsgId 才能把「撤回的那条」和「原来的内容」对上。
     */
    public static String readByCliMsgId(Context ctx, String cliMsgId) {
        if (ctx == null || cliMsgId == null || cliMsgId.length() == 0) {
            return null;
        }
        try {
            SQLiteDatabase db = helper(ctx).getReadableDatabase();
            Cursor c = db.rawQuery(
                    "SELECT content FROM messages WHERE cliMsgId = ? AND length(content) > 0 "
                            + "ORDER BY archivedAt DESC LIMIT 1",
                    new String[]{cliMsgId});
            try {
                if (c.moveToFirst()) {
                    String v = c.getString(0);
                    return (v == null || v.trim().length() == 0) ? null : v;
                }
            } finally {
                c.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "archive readByCliMsgId fail: " + t);
        }
        return null;
    }

    /** 按会话内序号读发送者（撤回配对校验用）。 */
    public static String readSenderBySeq(Context ctx, String threadId, int seq) {
        if (ctx == null || threadId == null || seq <= 0) {
            return null;
        }
        try {
            SQLiteDatabase db = helper(ctx).getReadableDatabase();
            Cursor c = db.rawQuery(
                    "SELECT sender FROM messages WHERE threadId = ? AND seq = ? LIMIT 1",
                    new String[]{threadId, String.valueOf(seq)});
            try {
                if (c.moveToFirst()) {
                    return c.getString(0);
                }
            } finally {
                c.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "archive readSenderBySeq fail: " + t);
        }
        return null;
    }

    public static String readByKey(Context ctx, String msgId) {
        if (ctx == null || msgId == null || msgId.length() == 0) {
            return null;
        }
        SQLiteDatabase db = null;
        Cursor c = null;
        try {
            db = helper(ctx).getReadableDatabase();
            c = db.rawQuery("SELECT content FROM messages WHERE msgId = ? LIMIT 1",
                    new String[]{msgId});
            if (c != null && c.moveToFirst()) {
                String v = c.getString(0);
                if (v != null && v.trim().length() > 0) {
                    return v;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "archive readByKey fail: " + t);
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** 「撤回信息抓取」总开关（默认开）。 */
    public static boolean isEnabled(Context ctx) {
        try {
            if (ctx == null) {
                return true;
            }
            return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean("enabled", true);
        } catch (Throwable t) {
            return true;   // 读不到就按开处理，不因为设置读取失败而丢存档
        }
    }

    /** 设置页调用：改开关。 */
    public static void setEnabled(Context ctx, boolean on) {
        try {
            if (ctx == null) {
                return;
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean("enabled", on).commit();
            Log.i(TAG, "archive enabled = " + on);
        } catch (Throwable t) {
            Log.w(TAG, "set archive enabled fail: " + t);
        }
    }

    /** 开关状态用于展示（设置页）。 */
    public static String enabledText(Context ctx) {
        return isEnabled(ctx) ? "已开启" : "已关闭";
    }

    /**
     * 读最近 N 条存档（跨会话，按存档时间倒序），给查看界面用。
     *
     * 每行格式：`时间  会话 | 内容`
     * 返回 null 表示读取失败；空数组表示没有存档。
     */
    public static String[] readRecent(Context ctx, int limit) {
        if (ctx == null) {
            return null;
        }
        SQLiteDatabase db = null;
        Cursor c = null;
        try {
            db = helper(ctx).getReadableDatabase();
            int n = limit <= 0 ? 100 : limit;
            // 优先显示会话名（跟谁聊的），没有就回退到 uid
            c = db.rawQuery(
                    "SELECT archivedAt, "
                            + "COALESCE(NULLIF(threadName, ''), threadId), "
                            + "content FROM messages "
                            + "ORDER BY archivedAt DESC LIMIT ?",
                    new String[]{String.valueOf(n)});
            java.util.ArrayList<String> out = new java.util.ArrayList<String>();
            java.text.SimpleDateFormat fmt =
                    new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US);
            while (c != null && c.moveToNext()) {
                String when;
                try {
                    when = fmt.format(new java.util.Date(c.getLong(0)));
                } catch (Throwable t) {
                    when = String.valueOf(c.getLong(0));
                }
                String thread = c.getString(1);
                String content = c.getString(2);
                // 优先显示会话名（跟谁聊的），没有就回退到 uid
                String who = (thread == null || thread.trim().length() == 0) ? "?" : thread;
                out.add(when + "  " + who + "  |  " + (content == null ? "" : content));
            }
            return out.toArray(new String[out.size()]);
        } catch (Throwable t) {
            Log.w(TAG, "archive readRecent fail: " + t);
            return null;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * 按会话读存档（测试/查看用）。
     * 返回 null 表示失败。
     */
    public static String[] readThread(Context ctx, String threadId, int limit) {
        if (ctx == null || threadId == null) {
            return null;
        }
        SQLiteDatabase db = null;
        Cursor c = null;
        try {
            db = helper(ctx).getReadableDatabase();
            c = db.rawQuery(
                    "SELECT timestamp, sender, content FROM messages "
                            + "WHERE threadId = ? ORDER BY timestamp DESC LIMIT ?",
                    new String[]{threadId, String.valueOf(limit <= 0 ? 50 : limit)});
            java.util.ArrayList<String> out = new java.util.ArrayList<String>();
            while (c != null && c.moveToNext()) {
                out.add(c.getLong(0) + "\t" + c.getString(1) + "\t" + c.getString(2));
            }
            return out.toArray(new String[out.size()]);
        } catch (Throwable t) {
            Log.w(TAG, "archive read fail: " + t);
            return null;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
