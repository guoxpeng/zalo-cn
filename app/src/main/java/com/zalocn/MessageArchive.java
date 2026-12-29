package com.zalocn;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/* JADX INFO: loaded from: classes2.dex */
public final class MessageArchive {
    private static final String DB_NAME = "archive.db";
    private static final int DB_VERSION = 4;
    private static final String PREFS = "zalocn_archive";
    private static final String TAG = "ZALO-ZH";
    private static volatile DBHelper helper;
    private static volatile ThreadPoolExecutor worker;

    private MessageArchive() {
    }

    private static ThreadPoolExecutor worker() {
        if (worker == null) {
            synchronized (MessageArchive.class) {
                if (worker == null) {
                    worker = new ThreadPoolExecutor(1, 1, 10L, TimeUnit.SECONDS, new LinkedBlockingQueue(1024), new ThreadFactoryImpl(), new ThreadPoolExecutor.DiscardOldestPolicy());
                }
            }
        }
        return worker;
    }

    private static final class ThreadFactoryImpl implements ThreadFactory {
        private final AtomicInteger seq;

        private ThreadFactoryImpl() {
            this.seq = new AtomicInteger(1);
        }

        @Override // java.util.concurrent.ThreadFactory
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "zalocn-archive-" + this.seq.getAndIncrement());
            thread.setDaemon(true);
            thread.setPriority(MessageArchive.DB_VERSION);
            return thread;
        }
    }

    private static DBHelper helper(Context context) {
        if (helper == null) {
            synchronized (MessageArchive.class) {
                if (helper == null) {
                    helper = new DBHelper(context.getApplicationContext());
                }
            }
        }
        return helper;
    }

    private static final class DBHelper extends SQLiteOpenHelper {
        DBHelper(Context context) {
            super(context, MessageArchive.DB_NAME, (SQLiteDatabase.CursorFactory) null, MessageArchive.DB_VERSION);
        }

        @Override // android.database.sqlite.SQLiteOpenHelper
        public void onCreate(SQLiteDatabase sQLiteDatabase) {
            sQLiteDatabase.execSQL("CREATE TABLE IF NOT EXISTS messages (msgId TEXT PRIMARY KEY, threadId TEXT, threadName TEXT DEFAULT '', sender TEXT, senderName TEXT DEFAULT '', content TEXT, timestamp INTEGER, archivedAt INTEGER, seq INTEGER DEFAULT -1, cliMsgId TEXT DEFAULT '', recalled INTEGER DEFAULT 0)");
            sQLiteDatabase.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_thread ON messages(threadId, timestamp)");
            sQLiteDatabase.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_cli ON messages(cliMsgId)");
            sQLiteDatabase.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_seq ON messages(threadId, seq)");
        }

        @Override // android.database.sqlite.SQLiteOpenHelper
        public void onUpgrade(SQLiteDatabase sQLiteDatabase, int i, int i2) {
            if (i < 2) {
                try {
                    sQLiteDatabase.execSQL("ALTER TABLE messages ADD COLUMN threadName TEXT DEFAULT ''");
                } catch (Throwable th) {
                }
                try {
                    sQLiteDatabase.execSQL("ALTER TABLE messages ADD COLUMN senderName TEXT DEFAULT ''");
                } catch (Throwable th2) {
                }
                try {
                    sQLiteDatabase.execSQL("ALTER TABLE messages ADD COLUMN recalled INTEGER DEFAULT 0");
                } catch (Throwable th3) {
                }
            }
            if (i < 3) {
                try {
                    sQLiteDatabase.execSQL("ALTER TABLE messages ADD COLUMN seq INTEGER DEFAULT -1");
                } catch (Throwable th4) {
                }
                try {
                    sQLiteDatabase.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_seq ON messages(threadId, seq)");
                } catch (Throwable th5) {
                }
            }
            if (i < MessageArchive.DB_VERSION) {
                try {
                    sQLiteDatabase.execSQL("ALTER TABLE messages ADD COLUMN cliMsgId TEXT DEFAULT ''");
                } catch (Throwable th6) {
                }
                try {
                    sQLiteDatabase.execSQL("CREATE INDEX IF NOT EXISTS idx_msg_cli ON messages(cliMsgId)");
                } catch (Throwable th7) {
                }
            }
        }
    }

    public static void save(Context context, String str, String str2, String str3, String str4, String str5, long j) {
        save(context, str, str2, str3, str4, str5, j, -1, "");
    }

    public static void save(Context context, String str, String str2, String str3, String str4, String str5, long j, int i) {
        save(context, str, str2, str3, str4, str5, j, i, "");
    }

    public static void save(Context context, final String str, final String str2, final String str3, final String str4, final String str5, final long j, final int i, final String str6) {
        if (context == null || str4 == null || str4.length() == 0 || !isEnabled(context) || str5 == null || str5.trim().length() == 0) {
            return;
        }
        try {
            final Context applicationContext = context.getApplicationContext();
            if (applicationContext == null) {
                return;
            }
            worker().execute(new Runnable() { // from class: com.zalocn.MessageArchive.1
                @Override // java.lang.Runnable
                public void run() {
                    try {
                        MessageArchive.insert(applicationContext, str, str2, str3, str4, str5, j, i, str6);
                    } catch (Throwable th) {
                        Log.w(MessageArchive.TAG, "archive save fail: " + th);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            Log.w(TAG, "archive queue full, dropped: " + str4);
        } catch (Throwable th) {
            Log.w(TAG, "archive enqueue fail: " + th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void insert(Context context, String str, String str2, String str3, String str4, String str5, long j, int i, String str6) {
        try {
            SQLiteDatabase writableDatabase = helper(context).getWritableDatabase();
            ContentValues contentValues = new ContentValues();
            contentValues.put("msgId", str4);
            if (str == null) {
                str = "";
            }
            contentValues.put("threadId", str);
            if (str2 == null) {
                str2 = "";
            }
            contentValues.put("threadName", str2);
            if (str3 == null) {
                str3 = "";
            }
            contentValues.put("sender", str3);
            contentValues.put("content", str5);
            contentValues.put("timestamp", Long.valueOf(j));
            contentValues.put("archivedAt", Long.valueOf(System.currentTimeMillis()));
            contentValues.put("seq", Integer.valueOf(i));
            if (str6 == null) {
                str6 = "";
            }
            contentValues.put("cliMsgId", str6);
            writableDatabase.insertWithOnConflict("messages", null, contentValues, DB_VERSION);
        } catch (Throwable th) {
            Log.w(TAG, "archive insert fail: " + th);
        }
    }

    public static int count(Context context) {
        if (context == null) {
            return -1;
        }
        Cursor cursorRawQuery = null;
        try {
            try {
                cursorRawQuery = helper(context).getReadableDatabase().rawQuery("SELECT COUNT(*) FROM messages", null);
                if (cursorRawQuery != null && cursorRawQuery.moveToFirst()) {
                    int i = cursorRawQuery.getInt(0);
                    if (cursorRawQuery != null) {
                        try {
                            cursorRawQuery.close();
                        } catch (Throwable th) {
                        }
                    }
                    return i;
                }
                if (cursorRawQuery != null) {
                    cursorRawQuery.close();
                }
            } catch (Throwable th2) {
            }
        } catch (Throwable th3) {
            try {
                Log.w(TAG, "archive count fail: " + th3);
                if (cursorRawQuery != null) {
                    cursorRawQuery.close();
                }
            } catch (Throwable th4) {
                if (cursorRawQuery != null) {
                    try {
                        cursorRawQuery.close();
                    } catch (Throwable th5) {
                    }
                }
                throw th4;
            }
        }
        return -1;
    }

    public static String readBySeq(Context context, String str, int i) {
        if (context == null || str == null || i <= 0) {
            return null;
        }
        try {
            Cursor cursorRawQuery = helper(context).getReadableDatabase().rawQuery("SELECT content FROM messages WHERE threadId = ? AND seq = ? LIMIT 1", new String[]{str, String.valueOf(i)});
            try {
                if (!cursorRawQuery.moveToFirst()) {
                    return null;
                }
                String string = cursorRawQuery.getString(0);
                if (string == null || string.trim().length() == 0) {
                    string = null;
                }
                return string;
            } finally {
                cursorRawQuery.close();
            }
        } catch (Throwable th) {
            Log.w(TAG, "archive readBySeq fail: " + th);
            return null;
        }
    }

    public static String readByCliMsgId(Context context, String str) {
        if (context == null || str == null || str.length() == 0) {
            return null;
        }
        try {
            Cursor cursorRawQuery = helper(context).getReadableDatabase().rawQuery("SELECT content FROM messages WHERE cliMsgId = ? AND length(content) > 0 ORDER BY archivedAt DESC LIMIT 1", new String[]{str});
            try {
                if (!cursorRawQuery.moveToFirst()) {
                    return null;
                }
                String string = cursorRawQuery.getString(0);
                if (string == null || string.trim().length() == 0) {
                    string = null;
                }
                return string;
            } finally {
                cursorRawQuery.close();
            }
        } catch (Throwable th) {
            Log.w(TAG, "archive readByCliMsgId fail: " + th);
            return null;
        }
    }

    public static String readSenderBySeq(Context context, String str, int i) {
        if (context == null || str == null || i <= 0) {
            return null;
        }
        try {
            Cursor cursorRawQuery = helper(context).getReadableDatabase().rawQuery("SELECT sender FROM messages WHERE threadId = ? AND seq = ? LIMIT 1", new String[]{str, String.valueOf(i)});
            try {
                if (!cursorRawQuery.moveToFirst()) {
                    return null;
                }
                return cursorRawQuery.getString(0);
            } finally {
                cursorRawQuery.close();
            }
        } catch (Throwable th) {
            Log.w(TAG, "archive readSenderBySeq fail: " + th);
            return null;
        }
    }

    public static String readByKey(Context context, String str) {
        Cursor cursorRawQuery;
        String string;
        if (context != null && str != null) {
            try {
                if (str.length() != 0) {
                    try {
                        cursorRawQuery = helper(context).getReadableDatabase().rawQuery("SELECT content FROM messages WHERE msgId = ? LIMIT 1", new String[]{str});
                        if (cursorRawQuery != null) {
                            try {
                                if (cursorRawQuery.moveToFirst() && (string = cursorRawQuery.getString(0)) != null && string.trim().length() > 0) {
                                    if (cursorRawQuery != null) {
                                        try {
                                            cursorRawQuery.close();
                                        } catch (Throwable th) {
                                        }
                                    }
                                    return string;
                                }
                            } catch (Throwable th2) {
                                try {
                                    Log.w(TAG, "archive readByKey fail: " + th2);
                                    if (cursorRawQuery != null) {
                                        cursorRawQuery.close();
                                    }
                                    return null;
                                } catch (Throwable th3) {
                                    if (cursorRawQuery != null) {
                                        try {
                                            cursorRawQuery.close();
                                        } catch (Throwable th4) {
                                        }
                                    }
                                    throw th3;
                                }
                            }
                        }
                        if (cursorRawQuery != null) {
                            cursorRawQuery.close();
                        }
                    } catch (Throwable th5) {
                        Log.w(TAG, "archive readByKey fail: " + th5);
                        return null;
                    }
                    return null;
                }
            } catch (Throwable th6) {
            }
        }
        return null;
    }

    public static boolean isEnabled(Context context) {
        if (context == null) {
            return true;
        }
        try {
            return context.getSharedPreferences(PREFS, 0).getBoolean("enabled", true);
        } catch (Throwable th) {
            return true;
        }
    }

    public static void setEnabled(Context context, boolean z) {
        if (context == null) {
            return;
        }
        try {
            context.getSharedPreferences(PREFS, 0).edit().putBoolean("enabled", z).commit();
            Log.i(TAG, "archive enabled = " + z);
        } catch (Throwable th) {
            Log.w(TAG, "set archive enabled fail: " + th);
        }
    }

    public static String enabledText(Context context) {
        return isEnabled(context) ? "已开启" : "已关闭";
    }

    public static String[] readRecent(Context context, int i) {
        Cursor cursorRawQuery;
        String strValueOf;
        if (context == null) {
            return null;
        }
        try {
            SQLiteDatabase readableDatabase = helper(context).getReadableDatabase();
            if (i <= 0) {
                i = 100;
            }
            cursorRawQuery = readableDatabase.rawQuery("SELECT archivedAt, COALESCE(NULLIF(threadName, ''), threadId), content FROM messages ORDER BY archivedAt DESC LIMIT ?", new String[]{String.valueOf(i)});
            try {
                ArrayList arrayList = new ArrayList();
                SimpleDateFormat simpleDateFormat = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
                while (cursorRawQuery != null && cursorRawQuery.moveToNext()) {
                    try {
                        strValueOf = simpleDateFormat.format(new Date(cursorRawQuery.getLong(0)));
                    } catch (Throwable th) {
                        strValueOf = String.valueOf(cursorRawQuery.getLong(0));
                    }
                    String string = cursorRawQuery.getString(1);
                    String string2 = cursorRawQuery.getString(2);
                    if (string == null || string.trim().length() == 0) {
                        string = "?";
                    }
                    StringBuilder sbAppend = new StringBuilder().append(strValueOf).append("  ").append(string).append("  |  ");
                    if (string2 == null) {
                        string2 = "";
                    }
                    arrayList.add(sbAppend.append(string2).toString());
                }
                String[] strArr = (String[]) arrayList.toArray(new String[arrayList.size()]);
                if (cursorRawQuery != null) {
                    try {
                        cursorRawQuery.close();
                    } catch (Throwable th2) {
                    }
                }
                return strArr;
            } catch (Throwable th3) {
                try {
                    Log.w(TAG, "archive readRecent fail: " + th3);
                    return null;
                } finally {
                    if (cursorRawQuery != null) {
                        try {
                            cursorRawQuery.close();
                        } catch (Throwable th4) {
                        }
                    }
                }
            }
        } catch (Throwable th5) {
            Log.w(TAG, "archive readRecent fail: " + th5);
            return null;
        }
    }

    public static String[] readThread(Context context, String str, int i) {
        Cursor cursorRawQuery;
        if (context == null || str == null) {
            return null;
        }
        try {
            SQLiteDatabase readableDatabase = helper(context).getReadableDatabase();
            if (i <= 0) {
                i = 50;
            }
            cursorRawQuery = readableDatabase.rawQuery("SELECT timestamp, sender, content FROM messages WHERE threadId = ? ORDER BY timestamp DESC LIMIT ?", new String[]{str, String.valueOf(i)});
            try {
                ArrayList arrayList = new ArrayList();
                while (cursorRawQuery != null && cursorRawQuery.moveToNext()) {
                    arrayList.add(cursorRawQuery.getLong(0) + "\t" + cursorRawQuery.getString(1) + "\t" + cursorRawQuery.getString(2));
                }
                String[] strArr = (String[]) arrayList.toArray(new String[arrayList.size()]);
                if (cursorRawQuery != null) {
                    try {
                        cursorRawQuery.close();
                    } catch (Throwable th) {
                    }
                }
                return strArr;
            } catch (Throwable th2) {
                try {
                    Log.w(TAG, "archive read fail: " + th2);
                    return null;
                } finally {
                    if (cursorRawQuery != null) {
                        try {
                            cursorRawQuery.close();
                        } catch (Throwable th3) {
                        }
                    }
                }
            }
        } catch (Throwable th4) {
            Log.w(TAG, "archive read fail: " + th4);
            return null;
        }
    }
}
