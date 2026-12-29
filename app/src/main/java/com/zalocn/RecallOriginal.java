package com.zalocn;

import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.text.Layout;
import android.text.SpannableString;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.View;
import com.translationandroid.ipc.SecureConfigIpc;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/* JADX INFO: loaded from: classes2.dex */
final class RecallOriginal {
    private static final int CACHE_LIMIT = 2000;
    private static volatile Class<?> CLASS_DX3 = null;
    private static final int MSG_STATUS_RECALLED = 4;
    private static final int MSG_TYPE_RECALLED = 36;
    private static final String RECALL_LABEL = "消息被撤回";
    private static final String TAG = "ZALO-ZH";
    private static final AtomicInteger DIAG7 = new AtomicInteger(0);
    private static int originalColor = -3917;
    private static volatile Boolean enabled = null;
    private static final Map<String, String> ORIGINAL_BY_KEY = new ConcurrentHashMap();
    private static final Map<Object, Integer> ROW_SEQ = new ConcurrentHashMap();
    private static final Map<String, String> CLI_BY_SEQ = new ConcurrentHashMap();
    private static final Map<String, Integer> STATUS_BY_SEQ = new ConcurrentHashMap();
    private static final Map<String, Object> WAITING_PREV = new ConcurrentHashMap();
    private static final Map<String, Integer> TYPE_BY_SEQ = new ConcurrentHashMap();
    private static final Map<String, WeakReference<View>> WAITING_ARCHIVE = new ConcurrentHashMap();
    private static final Map<String, Long> MISSING_UNTIL = new ConcurrentHashMap();
    private static final Set<String> IN_FLIGHT_ARCHIVE = ConcurrentHashMap.newKeySet();
    private static final long MISSING_TTL_MS = 60000L;
    private static volatile boolean dbAntiRecallInstalled = false;
    private static final ThreadLocal<Boolean> DB_GUARD = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };
    private static final Pattern SQL_CLI_PATTERN = Pattern.compile("(?i)CliMsgId\\s*=\\s*'?([0-9]+)'?");

    private RecallOriginal() {
    }

    /**
     * Persistence-layer anti-recall (local SQLite only, zero network/server interaction).
     * Mirrors the approach used by open-source WeChat/QQ/ZaloX anti-recall modules:
     * when Zalo updates a ChatContent row to MsgType=36 (recalled) and clears MsgContent,
     * preserve the original MsgContent in-place and mirror it to archive.db.
     */
    static void installDbAntiRecall() {
        if (dbAntiRecallInstalled) {
            return;
        }
        dbAntiRecallInstalled = true;
        try {
            XposedBridge.hookMethod(
                    SQLiteDatabase.class.getDeclaredMethod(
                            "updateWithOnConflict",
                            String.class, ContentValues.class, String.class, String[].class, Integer.TYPE),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(XC_MethodHook.MethodHookParam param) {
                            handleDbRecallUpdate(
                                    (SQLiteDatabase) param.thisObject,
                                    (String) param.args[0],
                                    (ContentValues) param.args[1],
                                    (String) param.args[2],
                                    (String[]) param.args[3]);
                        }
                    });
            XposedBridge.hookMethod(
                    SQLiteDatabase.class.getDeclaredMethod(
                            "insertWithOnConflict",
                            String.class, String.class, ContentValues.class, Integer.TYPE),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(XC_MethodHook.MethodHookParam param) {
                            handleDbRecallInsert(
                                    (SQLiteDatabase) param.thisObject,
                                    (String) param.args[0],
                                    (ContentValues) param.args[2]);
                        }
                    });
            XposedBridge.hookMethod(
                    SQLiteDatabase.class.getDeclaredMethod("execSQL", String.class, Object[].class),
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(XC_MethodHook.MethodHookParam param) {
                            handleDbExecSql(
                                    (SQLiteDatabase) param.thisObject,
                                    (String) param.args[0],
                                    (Object[]) param.args[1]);
                        }
                    });
            XposedBridge.log("[ZALO-ZH] db anti-recall hooks installed (local SQLite only)");
        } catch (Throwable th) {
            dbAntiRecallInstalled = false;
            XposedBridge.log("[ZALO-ZH] db anti-recall hook fail: " + th);
        }
    }

    private static String threadIdFromDb(SQLiteDatabase db) {
        if (db == null) {
            return null;
        }
        try {
            String path = db.getPath();
            if (path == null) {
                return null;
            }
            int slash = path.lastIndexOf('/');
            String name = slash >= 0 ? path.substring(slash + 1) : path;
            if (!name.endsWith(".db")) {
                return null;
            }
            String id = name.substring(0, name.length() - 3);
            return id.matches("[0-9]+") ? id : null;
        } catch (Throwable th) {
            return null;
        }
    }

    private static boolean isEmptyContent(ContentValues values) {
        if (!values.containsKey("MsgContent")) {
            return true;
        }
        String s = values.getAsString("MsgContent");
        return s == null || s.trim().length() == 0;
    }

    private static void handleDbRecallUpdate(
            SQLiteDatabase db, String table, ContentValues values, String whereClause, String[] whereArgs) {
        if (!enabledNow() || Boolean.TRUE.equals(DB_GUARD.get())) {
            return;
        }
        if (db == null || !"ChatContent".equals(table) || values == null) {
            return;
        }
        Integer newType = values.getAsInteger("MsgType");
        if (newType == null || newType.intValue() != MSG_TYPE_RECALLED) {
            return;
        }
        String tid = threadIdFromDb(db);
        if (tid == null) {
            return;
        }
        DB_GUARD.set(Boolean.TRUE);
        Cursor c = null;
        try {
            String sql;
            String[] args;
            if (whereClause != null && whereClause.trim().length() > 0) {
                sql = "SELECT CliMsgId, MsgContent, MsgType, SenderId FROM ChatContent WHERE " + whereClause;
                args = whereArgs;
            } else {
                String cli = values.getAsString("CliMsgId");
                if (cli == null || cli.length() == 0) {
                    return;
                }
                sql = "SELECT CliMsgId, MsgContent, MsgType, SenderId FROM ChatContent WHERE CliMsgId = ?";
                args = new String[]{cli};
            }
            c = db.rawQuery(sql, args);
            int matched = 0;
            String singleContent = null;
            int singleType = 0;
            while (c != null && c.moveToNext()) {
                matched++;
                String cli = c.getString(0);
                String oldContent = c.getString(1);
                int oldType = c.getInt(2);
                String sender = c.getString(3);
                if (oldType == MSG_TYPE_RECALLED || oldContent == null || oldContent.trim().length() == 0 || cli == null || cli.length() == 0) {
                    continue;
                }
                String key = tid + "|" + cli;
                putOriginal(key, oldContent);
                MISSING_UNTIL.remove(key);
                archivePlainToModule(tid, sender, cli, key, oldContent);
                singleContent = oldContent;
                singleType = oldType;
                Log.i(TAG, "db anti-recall captured(update): key=" + key + " oldType=" + oldType + " len=" + oldContent.length());
            }
            if (matched == 1 && singleContent != null && isEmptyContent(values)) {
                values.put("MsgContent", singleContent);
                Log.i(TAG, "db anti-recall preserved MsgContent in-place: tid=" + tid + " oldType=" + singleType);
            }
        } catch (Throwable th) {
            Log.w(TAG, "handleDbRecallUpdate fail: " + th);
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
            DB_GUARD.set(Boolean.FALSE);
        }
    }

    private static void handleDbRecallInsert(SQLiteDatabase db, String table, ContentValues values) {
        if (!enabledNow() || Boolean.TRUE.equals(DB_GUARD.get())) {
            return;
        }
        if (db == null || !"ChatContent".equals(table) || values == null) {
            return;
        }
        Integer newType = values.getAsInteger("MsgType");
        if (newType == null || newType.intValue() != MSG_TYPE_RECALLED) {
            return;
        }
        String tid = threadIdFromDb(db);
        String cli = values.getAsString("CliMsgId");
        if (tid == null || cli == null || cli.length() == 0) {
            return;
        }
        DB_GUARD.set(Boolean.TRUE);
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT MsgContent, MsgType, SenderId FROM ChatContent WHERE CliMsgId = ? LIMIT 1", new String[]{cli});
            if (c != null && c.moveToFirst()) {
                String oldContent = c.getString(0);
                int oldType = c.getInt(1);
                String sender = c.getString(2);
                if (oldType != MSG_TYPE_RECALLED && oldContent != null && oldContent.trim().length() > 0) {
                    String key = tid + "|" + cli;
                    putOriginal(key, oldContent);
                    MISSING_UNTIL.remove(key);
                    archivePlainToModule(tid, sender, cli, key, oldContent);
                    if (isEmptyContent(values)) {
                        values.put("MsgContent", oldContent);
                        Log.i(TAG, "db anti-recall preserved MsgContent(insert): key=" + key + " oldType=" + oldType);
                    }
                }
            }
        } catch (Throwable th) {
            Log.w(TAG, "handleDbRecallInsert fail: " + th);
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
            DB_GUARD.set(Boolean.FALSE);
        }
    }

    private static void handleDbExecSql(SQLiteDatabase db, String sql, Object[] bindArgs) {
        if (!enabledNow() || Boolean.TRUE.equals(DB_GUARD.get()) || db == null || sql == null) {
            return;
        }
        if (!sql.contains("ChatContent") || !sql.contains("36")) {
            return;
        }
        String upper = sql.toUpperCase();
        if (!upper.contains("UPDATE") && !upper.contains("REPLACE")) {
            return;
        }
        String tid = threadIdFromDb(db);
        if (tid == null) {
            return;
        }
        String cli = null;
        Matcher m = SQL_CLI_PATTERN.matcher(sql);
        if (m.find()) {
            cli = m.group(1);
        }
        if (cli == null && bindArgs != null) {
            int whereIdx = upper.indexOf("WHERE");
            if (whereIdx >= 0 && upper.indexOf("CLIMSGID", whereIdx) >= 0) {
                for (int i = bindArgs.length - 1; i >= 0; i--) {
                    Object a = bindArgs[i];
                    if (a != null) {
                        String s = String.valueOf(a);
                        if (s.matches("[0-9]{10,20}")) {
                            cli = s;
                            break;
                        }
                    }
                }
            }
        }
        if (cli == null) {
            Log.i(TAG, "db anti-recall saw raw SQL without cliMsgId: tid=" + tid);
            return;
        }
        DB_GUARD.set(Boolean.TRUE);
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT MsgContent, MsgType, SenderId FROM ChatContent WHERE CliMsgId = ? LIMIT 1", new String[]{cli});
            if (c != null && c.moveToFirst()) {
                String oldContent = c.getString(0);
                int oldType = c.getInt(1);
                String sender = c.getString(2);
                if (oldType != MSG_TYPE_RECALLED && oldContent != null && oldContent.trim().length() > 0) {
                    String key = tid + "|" + cli;
                    putOriginal(key, oldContent);
                    MISSING_UNTIL.remove(key);
                    archivePlainToModule(tid, sender, cli, key, oldContent);
                    Log.i(TAG, "db anti-recall captured(execSQL): key=" + key + " oldType=" + oldType + " len=" + oldContent.length());
                }
            }
        } catch (Throwable th) {
            Log.w(TAG, "handleDbExecSql fail: " + th);
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
            DB_GUARD.set(Boolean.FALSE);
        }
    }

    private static void archivePlainToModule(String threadId, String sender, String cliMsgId, String msgId, String content) {
        try {
            Context context = HostContext.get();
            if (context == null || content == null || content.trim().length() == 0) {
                return;
            }
            Intent intent = new Intent(ArchiveReceiver.ACTION_ARCHIVE_MSG);
            intent.setClassName("com.zalocn", "com.zalocn.ArchiveReceiver");
            intent.putExtra("threadId", threadId == null ? "" : threadId);
            intent.putExtra("threadName", "");
            intent.putExtra("sender", sender == null ? "" : sender);
            intent.putExtra("msgId", msgId == null ? "" : msgId);
            intent.putExtra("content", content);
            intent.putExtra("timestamp", System.currentTimeMillis());
            intent.putExtra("seq", -1);
            intent.putExtra("cliMsgId", cliMsgId == null ? "" : cliMsgId);
            SecureConfigIpc.sendBroadcastWithIdentity(context, intent);
        } catch (Throwable ignored) {
        }
    }

    static void enableDiag7(int i) {
    }

    static String recalledLabel() {
        return RECALL_LABEL;
    }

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
            if (MISSING_UNTIL.size() > CACHE_LIMIT) {
                MISSING_UNTIL.clear();
            }
            if (ROW_SEQ.size() > CACHE_LIMIT) {
                ROW_SEQ.clear();
            }
        } catch (Throwable th) {
        }
    }

    private static boolean enabledNow() {
        Boolean bool = enabled;
        return bool == null || bool.booleanValue();
    }

    static void setEnabled(boolean z) {
        enabled = Boolean.valueOf(z);
    }

    static boolean isEnabled() {
        return enabledNow();
    }

    static void setOriginalColor(int i) {
        originalColor = i;
    }

    static boolean isRecalledOriginal(Object obj) {
        return isRecalledPrompt(obj);
    }

    static void putOriginal(String str, String str2) {
        if (str == null || str.length() == 0 || str2 == null || str2.trim().length() == 0) {
            return;
        }
        ORIGINAL_BY_KEY.put(str, str2);
        trimCaches();
    }

    static String getOriginal(String str) {
        if (str == null || str.length() == 0) {
            return null;
        }
        return ORIGINAL_BY_KEY.get(str);
    }

    private static int statusOfSeq(String str, int i) {
        Integer num;
        if (str == null || i <= 0 || (num = STATUS_BY_SEQ.get(str + "#" + i)) == null) {
            return -1;
        }
        return num.intValue();
    }

    static void onMessageArrived(Object obj, String str) {
        if (!enabledNow() || obj == null) {
            return;
        }
        try {
            if (isRecalledPrompt(obj)) {
                return;
            }
            Object rawText = getField(obj, "f");
            if (!(rawText instanceof String)) {
                return;
            }
            String str2 = (String) rawText;
            if (str2.trim().length() == 0) {
                return;
            }
            Object field = getField(obj, "b");
            Object field2 = getField(field, "a");
            Object field3 = getField(field, "c");
            if (field2 != null && field3 != null) {
                String cli = String.valueOf(field2);
                String tid = String.valueOf(field3);
                if (cli.length() == 0 || tid.length() == 0) {
                    return;
                }
                String str3 = tid + "|" + cli;
                putOriginal(str3, str2);
                MISSING_UNTIL.remove(str3);
                try {
                    int iSeqOf = seqOf(obj);
                    if (iSeqOf > 0) {
                        CLI_BY_SEQ.put(tid + "#" + iSeqOf, cli);
                        TYPE_BY_SEQ.put(tid + "#" + iSeqOf, Integer.valueOf(intOf(getField(obj, "p"))));
                        STATUS_BY_SEQ.put(tid + "#" + iSeqOf, Integer.valueOf(intOf(getField(obj, "s"))));
                    }
                } catch (Throwable th) {
                }
                Log.d(TAG, "archived on arrival(" + str + "): key=" + str3 + " len=" + str2.length());
                archiveToModule(str3, str2, obj);
            }
        } catch (Throwable th2) {
        }
    }

    private static void archiveToModule(String str, String str2, Object obj) {
        try {
            Context context = HostContext.get();
            if (context == null) {
                return;
            }
            String strSubstring = str.contains("|") ? str.substring(0, str.indexOf(124)) : str;
            String strValueOf = String.valueOf(getField(obj, "c"));
            Intent intent = new Intent(ArchiveReceiver.ACTION_ARCHIVE_MSG);
            intent.setClassName("com.zalocn", "com.zalocn.ArchiveReceiver");
            intent.putExtra("threadId", strSubstring);
            intent.putExtra("threadName", "");
            intent.putExtra("sender", strValueOf);
            intent.putExtra("msgId", str);
            intent.putExtra("content", str2);
            intent.putExtra("timestamp", System.currentTimeMillis());
            intent.putExtra("seq", seqOf(obj));
            if (str.contains("|")) {
                str = str.substring(str.indexOf(124) + 1);
            }
            intent.putExtra("cliMsgId", str);
            SecureConfigIpc.sendBroadcastWithIdentity(context, intent);
        } catch (Throwable th) {
        }
    }

    static void rememberCli(Object obj) {
        String strOriginalKeyOf;
        if (obj == null) {
            return;
        }
        try {
            int iIntOf = intOf(getField(obj, "e"));
            if (iIntOf <= 0) {
                return;
            }
            Object field = getField(obj, "b");
            Object field2 = getField(field, "a");
            Object field3 = getField(field, "c");
            if (field2 != null && field3 != null) {
                String str = String.valueOf(field3) + "#" + iIntOf;
                trimCaches();
                CLI_BY_SEQ.put(str, String.valueOf(field2));
                TYPE_BY_SEQ.put(str, Integer.valueOf(intOf(getField(obj, "p"))));
                STATUS_BY_SEQ.put(str, Integer.valueOf(intOf(getField(obj, "s"))));
                Object objRemove = WAITING_PREV.remove(str);
                if (objRemove instanceof View) {
                    try {
                        Object field4 = getField(objRemove, "i");
                        if (field4 != null && isRecalledPrompt(field4) && (strOriginalKeyOf = originalKeyOf(field4)) != null && strOriginalKeyOf.length() > 0) {
                            String original = getOriginal(strOriginalKeyOf);
                            if (original != null) {
                                applyRestored(strOriginalKeyOf, original);
                            } else {
                                requestOriginal(objRemove, strOriginalKeyOf);
                            }
                        }
                    } catch (Throwable th) {
                    }
                }
            }
        } catch (Throwable th2) {
        }
    }

    private static int typeOfSeq(String str, int i) {
        Integer num;
        if (str == null || i <= 0 || (num = TYPE_BY_SEQ.get(str + "#" + i)) == null) {
            return -1;
        }
        return num.intValue();
    }

    private static String cliOfSeq(String str, int i) {
        if (str == null || i <= 0) {
            return null;
        }
        return CLI_BY_SEQ.get(str + "#" + i);
    }

    static String recalledMessageKey(Object obj) {
        try {
            Object field = getField(obj, "b");
            Object field2 = getField(field, "a");
            Object field3 = getField(field, "c");
            if (field2 != null && field3 != null) {
                return String.valueOf(field3) + "|" + String.valueOf(field2);
            }
            return null;
        } catch (Throwable th) {
            return null;
        }
    }

    static String originalKeyOf(Object obj) {
        // Zalo recalls messages in place: MsgType becomes 36 and MsgContent is cleared,
        // while CliMsgId (b.a) and ThreadId (b.c) remain identical to the original message.
        return recalledMessageKey(obj);
    }

    static boolean isRecalledPrompt(Object obj) {
        if (!enabledNow() || obj == null) {
            return false;
        }
        try {
            return intOf(getField(obj, "p")) == MSG_TYPE_RECALLED;
        } catch (Throwable th) {
            return false;
        }
    }

    private static String selfUid() {
        try {
            Object obj = Class.forName("com.zing.zalocore.CoreUtility", false, HostContext.get() == null ? RecallOriginal.class.getClassLoader() : HostContext.get().getClassLoader()).getField("i").get(null);
            if ((obj instanceof String) && ((String) obj).length() > 0) {
                return (String) obj;
            }
        } catch (Throwable th) {
        }
        return selfUidFromDatabasesDir();
    }

    private static String selfUidFromDatabasesDir() {
        try {
            File[] fileArrListFiles = new File("/data/data/com.zing.zalo/databases").listFiles();
            if (fileArrListFiles == null) {
                return null;
            }
            for (int i = 0; i < fileArrListFiles.length; i++) {
                if (fileArrListFiles[i].isDirectory()) {
                    String name = fileArrListFiles[i].getName();
                    if (name.length() > 0 && name.length() <= 20 && name.matches("[0-9]+")) {
                        return name;
                    }
                }
            }
        } catch (Throwable th) {
        }
        return null;
    }

    static void askArchive(Object obj, Object obj2) {
        askArchive(obj, obj2, null);
    }

    static void askArchive(Object obj, Object obj2, String str) {
        if (str == null) {
            try {
                str = originalKeyOf(obj2);
            } catch (Throwable th) {
                return;
            }
        }
        if (str != null && str.length() > 0) {
            requestOriginal(obj, str);
        }
    }

    static String archiveKeyOf(Object obj) {
        try {
            Object field = getField(obj, "b");
            Object field2 = getField(field, "a");
            Object field3 = getField(field, "c");
            if (field2 != null && field3 != null) {
                return String.valueOf(field3) + "|" + String.valueOf(field2);
            }
            return null;
        } catch (Throwable th) {
            return null;
        }
    }

    private static String readOriginalFromZaloDb(String str, String str2) {
        SQLiteDatabase sQLiteDatabaseOpenDatabase;
        Cursor cursorRawQuery;
        String string;
        if (str == null || str.length() == 0 || str2 == null || str2.length() == 0) {
            return null;
        }
        try {
            String strSelfUid = selfUid();
            if (strSelfUid != null && strSelfUid.length() != 0) {
                try {
                    sQLiteDatabaseOpenDatabase = SQLiteDatabase.openDatabase("/data/data/com.zing.zalo/databases/" + strSelfUid + "/" + str + ".db", null, 1);
                    try {
                        cursorRawQuery = sQLiteDatabaseOpenDatabase.rawQuery("SELECT MsgContent FROM ChatContent WHERE CliMsgId = ? LIMIT 1", new String[]{str2});
                        if (cursorRawQuery != null) {
                            try {
                                if (cursorRawQuery.moveToFirst() && (string = cursorRawQuery.getString(0)) != null && string.trim().length() > 0) {
                                    if (cursorRawQuery != null) {
                                        try {
                                            cursorRawQuery.close();
                                        } catch (Throwable th) {
                                        }
                                    }
                                    if (sQLiteDatabaseOpenDatabase != null) {
                                        try {
                                            sQLiteDatabaseOpenDatabase.close();
                                        } catch (Throwable th2) {
                                        }
                                    }
                                    return string;
                                }
                            } catch (Throwable th3) {
                                if (cursorRawQuery != null) {
                                    try {
                                        cursorRawQuery.close();
                                    } catch (Throwable th4) {
                                    }
                                }
                                if (sQLiteDatabaseOpenDatabase != null) {
                                    try {
                                        sQLiteDatabaseOpenDatabase.close();
                                    } catch (Throwable th5) {
                                    }
                                }
                                throw th3;
                            }
                        }
                        if (cursorRawQuery != null) {
                            try {
                                cursorRawQuery.close();
                            } catch (Throwable th6) {
                            }
                        }
                        if (sQLiteDatabaseOpenDatabase != null) {
                            try {
                                sQLiteDatabaseOpenDatabase.close();
                            } catch (Throwable th7) {
                            }
                        }
                        return null;
                    } catch (Throwable th8) {
                        if (sQLiteDatabaseOpenDatabase != null) {
                            try {
                                sQLiteDatabaseOpenDatabase.close();
                            } catch (Throwable ignored) {
                            }
                        }
                        return null;
                    }
                } catch (Throwable th9) {
                    return null;
                }
            }
            return null;
        } catch (Throwable th10) {
            return null;
        }
    }

    static String readOriginalFromModule(Object obj, String str) {
        return null;
    }

    private static String readOriginalBySeq(String str, int i) {
        // Disabled: Zalo stores recalled rows in-place with MsgType=36 under the same CliMsgId;
        // querying rowid = seq - 1 matched an unrelated previous message.
        return null;
    }

    static String findOriginalOf(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            String strOriginalKeyOf = originalKeyOf(obj);
            String strOriginalTextOf = originalTextOf(obj);
            if (strOriginalTextOf != null) {
                return strOriginalTextOf;
            }
            String original = getOriginal(strOriginalKeyOf);
            if (original != null) {
                return original;
            }
            String originalFromZaloDb = readOriginalFromZaloDb(threadIdOf(obj), cliOf(obj));
            if (originalFromZaloDb != null) {
                putOriginal(strOriginalKeyOf, originalFromZaloDb);
                return originalFromZaloDb;
            }
            return null;
        } catch (Throwable th) {
            return null;
        }
    }

    static boolean isFromPeer(Object obj) {
        String str;
        if (obj == null) {
            return false;
        }
        try {
            String strSelfUid = selfUid();
            if (strSelfUid != null && strSelfUid.length() != 0 && (str = (String) getField(obj, "c")) != null && str.length() != 0) {
                return !strSelfUid.equals(str);
            }
            return false;
        } catch (Throwable th) {
            return false;
        }
    }

    /* JADX WARN: Type inference failed for: r2v13, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r2v14, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r7v10, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r7v11, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r7v9, types: [java.lang.Throwable] */
    static void selfCheck() {
        int i;
        int i2;
        Cursor cursor;
        try {
            String strSelfUid = selfUid();
            Log.i(TAG, "recall selfcheck: selfUid=" + strSelfUid);
            if (strSelfUid != null && strSelfUid.length() != 0) {
                File file = new File("/data/data/com.zing.zalo/databases/" + strSelfUid);
                Log.i(TAG, "recall selfcheck: dir=" + file + " exists=" + file.exists());
                if (!file.exists()) {
                    Log.w(TAG, "recall selfcheck: FAIL dir missing");
                    return;
                }
                File[] fileArrListFiles = file.listFiles();
                int i3 = 0;
                if (fileArrListFiles == null) {
                    i = 0;
                    i2 = 0;
                } else {
                    int i4 = 0;
                    i = 0;
                    i2 = 0;
                    for (int i5 = 0; i5 < fileArrListFiles.length; i5++) {
                        if (fileArrListFiles[i5].isFile()) {
                            String name = fileArrListFiles[i5].getName();
                            if (name.matches("[0-9]+\\.db")) {
                                i4++;
                                SQLiteDatabase sQLiteDatabase = null;
                                Cursor cursorRawQuery = null;
                                try {
                                    SQLiteDatabase sQLiteDatabaseOpenDatabase = SQLiteDatabase.openDatabase(fileArrListFiles[i5].getAbsolutePath(), null, 1);
                                    try {
                                        cursorRawQuery = sQLiteDatabaseOpenDatabase.rawQuery("SELECT CliMsgId FROM ChatContent WHERE MsgType = 36", null);
                                        String tid = name.substring(0, name.length() - 3);
                                        while (cursorRawQuery != null && cursorRawQuery.moveToNext()) {
                                            i++;
                                            String cli = cursorRawQuery.getString(0);
                                            if (readOriginalFromZaloDb(tid, cli) != null) {
                                                i2++;
                                            }
                                        }
                                        if (cursorRawQuery != null) {
                                            try {
                                                cursorRawQuery.close();
                                            } catch (Throwable th) {
                                            }
                                        }
                                        if (sQLiteDatabaseOpenDatabase != null) {
                                            try {
                                                sQLiteDatabaseOpenDatabase.close();
                                            } catch (Throwable th2) {
                                            }
                                        }
                                    } catch (Throwable th3) {
                                        Cursor errCursor = cursorRawQuery;
                                        SQLiteDatabase errDb = sQLiteDatabaseOpenDatabase;
                                        try {
                                            Log.w(TAG, "recall selfcheck: thread " + name + " read fail: " + th3);
                                            if (errCursor != null) {
                                                try {
                                                    errCursor.close();
                                                } catch (Throwable th4) {
                                                }
                                            }
                                            if (errDb != null) {
                                                errDb.close();
                                            }
                                        } catch (Throwable th5) {
                                            if (errCursor != null) {
                                                try {
                                                    errCursor.close();
                                                } catch (Throwable th6) {
                                                }
                                            }
                                            if (errDb != null) {
                                                try {
                                                    errDb.close();
                                                } catch (Throwable th7) {
                                                }
                                            }
                                            throw th5;
                                        }
                                    }
                                } catch (Throwable th8) {
                                    Log.w(TAG, "recall selfcheck: thread " + name + " open fail: " + th8);
                                }
                            }
                        }
                    }
                    i3 = i4;
                }
                Log.i(TAG, "recall selfcheck: threads=" + i3 + " recallRows=" + i + " originalHits=" + i2);
                return;
            }
            Log.w(TAG, "recall selfcheck: FAIL selfUid empty");
        } catch (Throwable th9) {
            Log.w(TAG, "recall selfcheck: fail " + th9);
        }
    }

    static String prevKeyOf(Object obj) {
        return null;
    }

    static String selfKeyOf(Object obj) {
        return null;
    }

    private static String threadIdOf(Object obj) {
        try {
            Object field = getField(getField(obj, "b"), "c");
            if (field == null) {
                return null;
            }
            return String.valueOf(field);
        } catch (Throwable th) {
            return null;
        }
    }

    private static String cliOf(Object obj) {
        try {
            Object field = getField(getField(obj, "b"), "a");
            if (field == null) {
                return null;
            }
            return String.valueOf(field);
        } catch (Throwable th) {
            return null;
        }
    }

    static String cliMsgIdOf(Object obj) {
        try {
            Object field = getField(getField(obj, "b"), "a");
            return field == null ? "" : String.valueOf(field);
        } catch (Throwable th) {
            return "";
        }
    }

    static String originalTextOf(Object obj) {
        try {
            Object raw = getField(obj, "f");
            if (raw instanceof String) {
                String str = ((String) raw).trim();
                if (str.length() > 0) {
                    if (str.startsWith("{") && str.endsWith("}")) {
                        try {
                            org.json.JSONObject j = new org.json.JSONObject(str);
                            for (String k : new String[]{"title", "desc", "caption", "msg", "text"}) {
                                String v = j.optString(k, "").trim();
                                if (v.length() > 0) {
                                    return v;
                                }
                            }
                            return "[非文本消息]";
                        } catch (Throwable ignored) {
                        }
                    }
                    return (String) raw;
                }
            }
            return null;
        } catch (Throwable th) {
            return null;
        }
    }

    static void probeConversation(Object obj) {
    }

    static String originalFromArchive(Object obj, Object obj2) {
        Context context;
        try {
            String strArchiveKeyOf = archiveKeyOf(obj2);
            if (strArchiveKeyOf != null && strArchiveKeyOf.length() != 0) {
                if (!(obj instanceof View)) {
                    context = null;
                } else {
                    context = ((View) obj).getContext();
                }
                if (context == null) {
                    context = HostContext.get();
                }
                if (context == null) {
                    return null;
                }
                return MessageArchive.readByKey(context, strArchiveKeyOf);
            }
            return null;
        } catch (Throwable th) {
            return null;
        }
    }

    static void requestOriginal(Object obj, final String str) {
        if (str == null || str.length() == 0) {
            return;
        }
        Context context;
        try {
            if (obj instanceof View) {
                WAITING_ARCHIVE.put(str, new WeakReference<View>((View) obj));
                context = ((View) obj).getContext();
            } else {
                context = null;
            }
            if (context == null) {
                context = HostContext.get();
            }
            if (context == null) {
                return;
            }
            Long missUntil = MISSING_UNTIL.get(str);
            long now = System.currentTimeMillis();
            if (missUntil != null && now < missUntil.longValue()) {
                return;
            }
            if (!IN_FLIGHT_ARCHIVE.add(str)) {
                return;
            }
            trimCaches();
            String cliMsgId = str.contains("|") ? str.substring(str.indexOf(124) + 1) : str;
            Intent intent = new Intent(ArchiveReceiver.ACTION_REQ_RESTORE);
            intent.setClassName("com.zalocn", "com.zalocn.ArchiveReceiver");
            intent.putExtra("msgId", str);
            intent.putExtra("cliMsgId", cliMsgId);
            intent.putExtra("replyTo", "com.zing.zalo");
            SecureConfigIpc.sendOrderedBroadcastWithIdentity(context, intent, null, new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent replyIntent) {
                    IN_FLIGHT_ARCHIVE.remove(str);
                    try {
                        Bundle extras = getResultExtras(false);
                        String content = extras == null ? null : extras.getString("content");
                        if (content != null && content.trim().length() > 0) {
                            MISSING_UNTIL.remove(str);
                            RecallOriginal.applyRestored(str, content);
                        } else {
                            MISSING_UNTIL.put(str, Long.valueOf(System.currentTimeMillis() + MISSING_TTL_MS));
                        }
                    } catch (Throwable th) {
                        MISSING_UNTIL.put(str, Long.valueOf(System.currentTimeMillis() + MISSING_TTL_MS));
                        Log.w(RecallOriginal.TAG, "restore result fail: " + th);
                    }
                }
            }, null, 0, null, null);
            Log.d(TAG, "recall request original: key=" + str);
        } catch (Throwable th) {
            IN_FLIGHT_ARCHIVE.remove(str);
            Log.w(TAG, "requestOriginal fail: " + th);
        }
    }

    static void applyRestored(String str, String str2) {
        if (str == null || str.length() == 0 || str2 == null || str2.trim().length() == 0) {
            return;
        }
        try {
            MISSING_UNTIL.remove(str);
            putOriginal(str, str2);
            Log.i(TAG, "recall restored: key=" + str + " len=" + str2.length());
            WeakReference<View> ref = WAITING_ARCHIVE.get(str);
            View v = ref == null ? null : ref.get();
            if (v != null) {
                rebindRow(v, str);
            } else {
                WAITING_ARCHIVE.remove(str);
                rebindAllRecallRows();
            }
        } catch (Throwable th) {
            Log.w(TAG, "applyRestored fail: " + th);
        }
    }

    private static void rebindAllRecallRows() {
        try {
            Iterator<Map.Entry<String, WeakReference<View>>> it = WAITING_ARCHIVE.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, WeakReference<View>> entry = it.next();
                View v = entry.getValue() == null ? null : entry.getValue().get();
                if (v == null) {
                    it.remove();
                } else {
                    rebindRow(v, entry.getKey());
                }
            }
        } catch (Throwable th) {
        }
    }

    private static void applyText(Object obj, String str) {
        String str2;
        try {
            if (isRecalledPrompt(getField(obj, "i")) && (str2 = (String) getField(obj, "n7")) != null && str2.length() != 0 && !str2.contains(str)) {
                setField(obj, "n7", "消息被撤回\n" + str);
                colorizeOriginal(obj);
            }
        } catch (Throwable th) {
            Log.w(TAG, "applyText fail: " + th);
        }
    }

    private static void rebindRow(final View view, final String expectedKey) {
        if (view == null) {
            return;
        }
        try {
            view.post(new Runnable() { // from class: com.zalocn.RecallOriginal.1
                @Override // java.lang.Runnable
                public void run() {
                    String original;
                    String str;
                    try {
                        Object field = RecallOriginal.getField(view, "i");
                        if (field == null || !RecallOriginal.isRecalledPrompt(field)) {
                            return;
                        }
                        String curKey = RecallOriginal.originalKeyOf(field);
                        if (expectedKey != null && !expectedKey.equals(curKey)) {
                            return;
                        }
                        if ((original = RecallOriginal.getOriginal(curKey)) != null && (str = (String) RecallOriginal.getField(view, "n7")) != null && str.length() != 0) {
                            if (!str.contains(original)) {
                                RecallOriginal.setField(view, "n7", str + "\n" + original);
                                Log.i(RecallOriginal.TAG, "recall n7 updated key=" + curKey);
                                RecallOriginal.rebuildTextLayout(view, field);
                            }
                            RecallOriginal.colorizeOriginal(view);
                            Method methodFindMethod = RecallOriginal.findMethod(view.getClass(), "B1", new Class[0]);
                            if (methodFindMethod != null) {
                                methodFindMethod.invoke(view, new Object[0]);
                            }
                            Method methodFindMethod2 = RecallOriginal.findMethod(view.getClass(), "I1", new Class[0]);
                            if (methodFindMethod2 != null) {
                                methodFindMethod2.invoke(view, new Object[0]);
                            }
                            view.requestLayout();
                            view.invalidate();
                            Log.i(RecallOriginal.TAG, "recall row rebound key=" + curKey);
                        }
                    } catch (Throwable th) {
                        Log.w(RecallOriginal.TAG, "rebindRow fail: " + th);
                    }
                }
            });
        } catch (Throwable th) {
            Log.w(TAG, "rebindRow fail: " + th);
        }
    }

    private static void rebuildLayout(Object obj, Object obj2) {
        int width;
        try {
            Object field = getField(obj, "j");
            Method methodFindMethod = findMethod(obj.getClass(), "p2", new Class[]{obj2.getClass(), CLASS_DX3});
            if (methodFindMethod == null) {
                Log.d(TAG, "recall p2 missing");
            } else {
                methodFindMethod.invoke(obj, obj2, field);
                Log.d(TAG, "recall p2 ok");
            }
            setField(obj, "i8", null);
            Method methodFindI2 = findI2(obj.getClass(), obj2.getClass());
            if (methodFindI2 != null) {
                try {
                    width = ((Number) obj.getClass().getMethod("getBubbleMaxWidth", new Class[0]).invoke(obj, new Object[0])).intValue();
                } catch (Throwable th) {
                    width = 0;
                }
                if (width <= 0 && (obj instanceof View)) {
                    width = ((View) obj).getWidth();
                }
                methodFindI2.invoke(obj, obj2, field, Integer.valueOf(width));
            }
            Method methodFindMethod2 = findMethod(obj.getClass(), "B1", new Class[0]);
            if (methodFindMethod2 != null) {
                methodFindMethod2.invoke(obj, new Object[0]);
            }
            Method methodFindMethod3 = findMethod(obj.getClass(), "I1", new Class[0]);
            if (methodFindMethod3 != null) {
                methodFindMethod3.invoke(obj, new Object[0]);
            }
            if (obj instanceof View) {
                try {
                    ((View) obj).requestLayout();
                } catch (Throwable th2) {
                }
            }
        } catch (Throwable th3) {
            Log.w(TAG, "rebuildLayout fail: " + th3);
        }
    }

    private static Method findI2(Class<?> cls, Class<?> cls2) {
        if (CLASS_DX3 == null) {
            return null;
        }
        return findMethod(cls, "i2", new Class[]{cls2, CLASS_DX3, Integer.TYPE});
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void rebuildTextLayout(Object obj, Object obj2) {
        try {
            Object field = getField(obj, "j");
            Method methodFindI2 = findI2(obj.getClass(), obj2.getClass());
            if (methodFindI2 == null) {
                return;
            }
            int width = 0;
            try {
                width = ((Number) obj.getClass().getMethod("getBubbleMaxWidth", new Class[0]).invoke(obj, new Object[0])).intValue();
            } catch (Throwable th) {
            }
            if (width <= 0 && (obj instanceof View)) {
                width = ((View) obj).getWidth();
            }
            if (width <= 0) {
                return;
            }
            setField(obj, "i8", null);
            methodFindI2.invoke(obj, obj2, field, Integer.valueOf(width));
        } catch (Throwable th2) {
            Log.w(TAG, "rebuildTextLayout fail: " + th2);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static Method findMethod(Class<?> cls, String str, Class<?>[] clsArr) {
        while (cls != null) {
            try {
                Method declaredMethod = cls.getDeclaredMethod(str, clsArr);
                declaredMethod.setAccessible(true);
                return declaredMethod;
            } catch (NoSuchMethodException e) {
                cls = cls.getSuperclass();
            } catch (Throwable th) {
                return null;
            }
        }
        return null;
    }

    static void setDx3Class(Class<?> cls) {
        CLASS_DX3 = cls;
    }

    static boolean isRecalledMessage(Object obj) {
        return obj != null && intOf(getField(obj, "p")) == MSG_TYPE_RECALLED;
    }

    static int seqOf(Object obj) {
        if (obj == null) {
            return -1;
        }
        return intOf(getField(obj, "e"));
    }

    static boolean isRecallRow(Object obj) {
        if (obj == null) {
            return false;
        }
        try {
            return isRecalledPrompt(getField(obj, "i"));
        } catch (Throwable th) {
            return false;
        }
    }

    static boolean hasOriginal(Object obj) {
        return isRecalledOriginal(obj);
    }

    static void onMessage(Object obj, Object obj2) {
        try {
            rememberCli(obj2);
        } catch (Throwable th) {
        }
    }

    static void onRowBound(Object obj) {
    }

    private static String strOf(Object obj) {
        if (obj instanceof String) {
            String strSubstring = (String) obj;
            StringBuilder sbAppend = new StringBuilder().append("\"");
            if (strSubstring.length() > 40) {
                strSubstring = strSubstring.substring(0, 40);
            }
            return sbAppend.append(strSubstring).append("\"").toString();
        }
        return String.valueOf(obj);
    }

    static Object getField(Object obj, String str) {
        try {
            for (Class<?> superclass = obj.getClass(); superclass != null; superclass = superclass.getSuperclass()) {
                try {
                    Field declaredField = superclass.getDeclaredField(str);
                    declaredField.setAccessible(true);
                    return declaredField.get(obj);
                } catch (NoSuchFieldException e) {
                }
            }
            return null;
        } catch (Throwable th) {
            return null;
        }
    }

    static void setField(Object obj, String str, Object obj2) {
        try {
            for (Class<?> superclass = obj.getClass(); superclass != null; superclass = superclass.getSuperclass()) {
                try {
                    Field declaredField = superclass.getDeclaredField(str);
                    declaredField.setAccessible(true);
                    declaredField.set(obj, obj2);
                    return;
                } catch (NoSuchFieldException e) {
                }
            }
        } catch (Throwable th) {
            Log.w(TAG, "setField " + str + " fail: " + th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static int intOf(Object obj) {
        if (obj instanceof Number) {
            return ((Number) obj).intValue();
        }
        return 0;
    }

    static void ensureRecallText(Object obj) {
        if (!enabledNow() || obj == null) {
            return;
        }
        try {
            Object field = getField(obj, "i");
            if (!isRecalledPrompt(field)) {
                return;
            }
            String strOriginalKeyOf = originalKeyOf(field);
            String original = getOriginal(strOriginalKeyOf);
            if (original == null) {
                original = originalTextOf(field);
            }
            if (original == null) {
                original = readOriginalBySeq(threadIdOf(field), seqOf(field));
            }
            if (original == null) {
                original = readOriginalFromZaloDb(threadIdOf(field), cliOf(field));
            }
            if (original == null) {
                Object field2 = getField(getField(field, "b"), "c");
                int iIntOf = intOf(getField(field, "e"));
                if (field2 != null && iIntOf > 1) {
                    WAITING_PREV.put(String.valueOf(field2) + "#" + (iIntOf - 1), obj);
                }
                askArchive(obj, field, strOriginalKeyOf);
                return;
            }
            String str = (String) getField(obj, "n7");
            if (str != null && str.indexOf(10) >= 0) {
                colorizeOriginal(obj);
            }
        } catch (Throwable th) {
            Log.w(TAG, "ensureRecallText fail: " + th);
        }
    }

    static void markRecalledRow(Object obj) {
        if (obj == null) {
            return;
        }
        try {
            Object field = getField(obj, "i");
            if (field != null) {
                ROW_SEQ.put(obj, Integer.valueOf(intOf(getField(field, "e"))));
            }
        } catch (Throwable th) {
        }
    }

    static void colorizeOriginal(Object obj) {
        String str;
        int i;
        if (!enabledNow() || obj == null) {
            return;
        }
        try {
            if (isRecalledPrompt(getField(obj, "i")) && (str = (String) getField(obj, "n7")) != null && str.indexOf(10) >= 0) {
                Object field = getField(obj, "A7");
                if (!(field instanceof StaticLayout)) {
                    return;
                }
                StaticLayout staticLayout = (StaticLayout) field;
                if (str != null && str.length() != 0) {
                    int i2 = 0;
                    while (true) {
                        if (i2 >= str.length()) {
                            i = -1;
                            break;
                        } else if (str.charAt(i2) != '\n') {
                            i2++;
                        } else {
                            i = i2 + 1;
                            break;
                        }
                    }
                    if (i >= 0 && i < str.length()) {
                        int color = originalColor;
                        if (obj instanceof View) {
                            try {
                                boolean dark = (((View) obj).getContext().getResources().getConfiguration().uiMode & 48) == 32;
                                color = dark ? -11930 : -4959479; // dark: #FFD166, light: #B45309
                            } catch (Throwable ignored) {
                            }
                        }
                        SpannableString spannableString = new SpannableString(str);
                        spannableString.setSpan(new ForegroundColorSpan(color), i, str.length(), 33);
                        StaticLayout staticLayoutRebuildLayout = rebuildLayout(spannableString, staticLayout, staticLayout.getWidth());
                        if (staticLayoutRebuildLayout == null) {
                            return;
                        }
                        setField(obj, "A7", staticLayoutRebuildLayout);
                        setField(obj, "E7", spannableString);
                        setField(obj, "D7", Integer.valueOf(staticLayoutRebuildLayout.getHeight()));
                        setField(obj, "C7", Integer.valueOf(staticLayoutRebuildLayout.getWidth()));
                        Log.d(TAG, "recall original colored: h=" + staticLayoutRebuildLayout.getHeight() + " w=" + staticLayoutRebuildLayout.getWidth());
                    }
                }
            }
        } catch (Throwable th) {
            Log.w(TAG, "colorizeOriginal fail: " + th);
        }
    }

    private static StaticLayout rebuildLayout(CharSequence charSequence, StaticLayout staticLayout, int i) {
        try {
            if (i <= 0) {
                i = staticLayout.getWidth();
            }
            if (i <= 0) {
                return null;
            }
            TextPaint textPaint = (TextPaint) staticLayout.getClass().getMethod("getPaint", new Class[0]).invoke(staticLayout, new Object[0]);
        Layout.Alignment alignment = (Layout.Alignment) staticLayout.getClass().getMethod("getAlignment", new Class[0]).invoke(staticLayout, new Object[0]);
        float fFloatValue = 0.0f;
        try {
            Object objInvoke = staticLayout.getClass().getMethod("getLineSpacing", new Class[0]).invoke(staticLayout, new Object[0]);
            if (objInvoke instanceof Float) {
                fFloatValue = ((Float) objInvoke).floatValue();
            }
        } catch (Throwable th2) {
        }
        boolean zBooleanValue = true;
        try {
            Object objInvoke2 = staticLayout.getClass().getMethod("getIncludePad", new Class[0]).invoke(staticLayout, new Object[0]);
            if (objInvoke2 instanceof Boolean) {
                zBooleanValue = ((Boolean) objInvoke2).booleanValue();
            }
        } catch (Throwable th3) {
        }
        Class<?> cls = Class.forName("android.text.StaticLayout$Builder");
        Object objInvoke3 = cls.getMethod("obtain", CharSequence.class, Integer.TYPE, Integer.TYPE, TextPaint.class, Integer.TYPE).invoke(null, charSequence, 0, Integer.valueOf(charSequence.length()), textPaint, Integer.valueOf(i));
        try {
            cls.getMethod("setAlignment", Layout.Alignment.class).invoke(objInvoke3, alignment);
        } catch (Throwable th4) {
        }
        try {
            cls.getMethod("setLineSpacing", Float.TYPE, Float.TYPE).invoke(objInvoke3, Float.valueOf(fFloatValue), Float.valueOf(1.0f));
        } catch (Throwable th5) {
        }
        try {
            cls.getMethod("setIncludePad", Boolean.TYPE).invoke(objInvoke3, Boolean.valueOf(zBooleanValue));
        } catch (Throwable th6) {
        }
        Object objInvoke4 = cls.getMethod("build", new Class[0]).invoke(objInvoke3, new Object[0]);
            if (!(objInvoke4 instanceof StaticLayout)) {
                return null;
            }
            return (StaticLayout) objInvoke4;
        } catch (Throwable th) {
            Log.w(TAG, "rebuildLayout(sp) fail: " + th);
            return null;
        }
    }
}
