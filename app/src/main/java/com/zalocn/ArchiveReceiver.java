package com.zalocn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import com.translationandroid.ipc.SecureConfigIpc;

/* JADX INFO: loaded from: classes2.dex */
public class ArchiveReceiver extends BroadcastReceiver {
    public static final String ACTION_ARCHIVE_MSG = "com.zalocn.ARCHIVE_MSG";
    public static final String ACTION_REQ_RESTORE = "com.zalocn.REQ_RESTORE";
    public static final String ACTION_RET_RESTORE = "com.zalocn.RET_RESTORE";
    private static final String HOST_PKG = "com.zing.zalo";
    private static final String TAG = "ZALO-ZH";
    private Context ctx;

    @Override // android.content.BroadcastReceiver
    public void onReceive(Context context, Intent intent) {
        try {
            this.ctx = context;
            if (intent == null) {
                return;
            }
            String action = intent.getAction();
            if (ACTION_REQ_RESTORE.equals(action)) {
                if (!trusted()) {
                    Log.w(TAG, "restore reject: untrusted sender");
                    return;
                } else {
                    handleRestore(context, intent);
                    return;
                }
            }
            if (!ACTION_ARCHIVE_MSG.equals(action)) {
                return;
            }
            if (!trusted()) {
                Log.w(TAG, "archive reject: untrusted sender");
            } else {
                MessageArchive.save(context, intent.getStringExtra("threadId"), intent.getStringExtra("threadName"), intent.getStringExtra("sender"), intent.getStringExtra("msgId"), intent.getStringExtra("content"), intent.getLongExtra("timestamp", 0L), intent.getIntExtra("seq", -1), intent.getStringExtra("cliMsgId"));
            }
        } catch (Throwable th) {
            Log.e(TAG, "archive receiver fail: " + th);
        }
    }

    private void handleRestore(final Context context, Intent intent) {
        try {
            final String stringExtra = intent.getStringExtra("msgId");
            final String cliExtra = intent.getStringExtra("cliMsgId");
            if ((stringExtra == null || stringExtra.length() == 0) && (cliExtra == null || cliExtra.length() == 0)) {
                return;
            }
            if (isOrderedBroadcast()) {
                Bundle out = new Bundle();
                String content = lookupOriginal(context, stringExtra, cliExtra);
                if (content != null && content.length() > 0) {
                    out.putBoolean("ok", true);
                    out.putString("msgId", stringExtra == null ? "" : stringExtra);
                    out.putString("content", content);
                    setResultCode(-1);
                    Log.i(TAG, "restore reply(ordered): key=" + stringExtra + " len=" + content.length());
                } else {
                    out.putBoolean("ok", false);
                    setResultCode(0);
                }
                setResultExtras(out);
                return;
            }
            final String stringExtra2 = intent.getStringExtra("replyTo");
            new Thread(new Runnable() { // from class: com.zalocn.ArchiveReceiver.1
                @Override // java.lang.Runnable
                public void run() {
                    try {
                        String byKey = lookupOriginal(context, stringExtra, cliExtra);
                        if (byKey != null && byKey.length() != 0) {
                            Intent intent2 = new Intent(ArchiveReceiver.ACTION_RET_RESTORE);
                            intent2.putExtra("msgId", stringExtra);
                            intent2.putExtra("content", byKey);
                            if (stringExtra2 != null && stringExtra2.length() > 0) {
                                intent2.setPackage(stringExtra2);
                            } else {
                                intent2.setPackage(ArchiveReceiver.HOST_PKG);
                            }
                            SecureConfigIpc.sendBroadcastWithIdentity(context, intent2);
                            Log.i(ArchiveReceiver.TAG, "restore reply: key=" + stringExtra + " len=" + byKey.length());
                        }
                    } catch (Throwable th) {
                        Log.w(ArchiveReceiver.TAG, "restore reply fail: " + th);
                    }
                }
            }, "zalocn-restore").start();
        } catch (Throwable th) {
            Log.w(TAG, "handleRestore fail: " + th);
        }
    }

    private static String lookupOriginal(Context context, String msgId, String cliMsgId) {
        String content = null;
        if (msgId != null && msgId.length() > 0) {
            content = MessageArchive.readByKey(context, msgId);
        }
        if ((content == null || content.trim().length() == 0) && cliMsgId != null && cliMsgId.length() > 0) {
            content = MessageArchive.readByCliMsgId(context, cliMsgId);
        }
        if (content == null || content.trim().length() == 0) {
            if (msgId != null && msgId.contains("|")) {
                String tail = msgId.substring(msgId.indexOf('|') + 1);
                if (tail.length() > 0) {
                    content = MessageArchive.readByCliMsgId(context, tail);
                }
            }
        }
        return (content == null || content.trim().length() == 0) ? null : content;
    }

    private boolean trusted() {
        return SecureConfigIpc.isTrustedBroadcastSender(this, this.ctx, HOST_PKG);
    }
}
