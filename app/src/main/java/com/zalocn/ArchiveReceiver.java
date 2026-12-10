package com.zalocn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 消息存档广播入口：宿主进程（Zalo）把消息原文交给模块进程落盘。
 *
 * 【为什么需要跨进程】
 *   hook 运行在 Zalo 进程，而存档库在模块自己的目录
 *   /data/data/com.zalocn/databases/ —— Android 权限隔离，
 *   Zalo 进程写不了模块的私有目录。
 *   （Zalo 也只有 READ_MEDIA_* 权限，写不了 sdcard。）
 *
 * 【为什么用广播而不是 ContentProvider】
 *   ContentProvider 在 Android 11+ 被包可见性（package visibility）拦住：
 *   Zalo 看不见 com.zalocn，调 content://com.zalocn.* 会失败。
 *   而「显式组件的广播」（setClassName 指定目标）不受该限制 ——
 *   这正是修配置读取时验证过的路径（日志里的 config from broadcast）。
 *
 * 【为什么是普通广播、不是有序广播】
 *   有序广播 + wait() 会阻塞发送方主线程。
 *   上次 Zalo 连续 5 次 ANR 就是 ConfigBridge 在 UI 线程
 *   sendOrderedBroadcast + lock.wait(900) 造成的。
 *   这里用 sendBroadcast（异步、非阻塞），丢一条存档也不能卡住消息渲染。
 *
 * 【安全】
 *   校验发送方 uid 是否属于 Zalo，不接受其它应用写入。
 *
 * 【与 WXFY 的关系】
 *   架构同 ConfigReceiver（母版 = WXFY 的配置桥接），
 *   差异只是 action 与承载的数据。
 */
public class ArchiveReceiver extends BroadcastReceiver {

    /** 宿主进程提交消息存档的动作。 */
    public static final String ACTION_ARCHIVE_MSG = "com.zalocn.ARCHIVE_MSG";

    /** 宿主进程请求某条消息的存档原文（撤回回填用）。 */
    public static final String ACTION_REQ_RESTORE = "com.zalocn.REQ_RESTORE";

    /** 模块进程回给宿主进程的存档原文。 */
    public static final String ACTION_RET_RESTORE = "com.zalocn.RET_RESTORE";

    private static final String TAG = "ZALO-ZH";

    /** 允许提交存档的宿主包名。 */
    private static final String HOST_PKG = "com.zing.zalo";

    private Context ctx;

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            this.ctx = context;
            if (intent == null) {
                return;
            }
            String action = intent.getAction();
            // 撤回回填：宿主进程来要某条消息的原文
            if (ACTION_REQ_RESTORE.equals(action)) {
                if (!trusted()) {
                    Log.w(TAG, "restore reject: untrusted sender");
                    return;
                }
                handleRestore(context, intent);
                return;
            }
            if (!ACTION_ARCHIVE_MSG.equals(action)) {
                return;
            }
            if (!trusted()) {
                Log.w(TAG, "archive reject: untrusted sender");
                return;
            }
            String threadId = intent.getStringExtra("threadId");
            String threadName = intent.getStringExtra("threadName");
            String sender = intent.getStringExtra("sender");
            String msgId = intent.getStringExtra("msgId");
            String content = intent.getStringExtra("content");
            long ts = intent.getLongExtra("timestamp", 0L);
            int seq = intent.getIntExtra("seq", -1);
            String cliMsgId = intent.getStringExtra("cliMsgId");

            // 非阻塞入队，立即返回（绝不在这里 wait）
            MessageArchive.save(context, threadId, threadName, sender, msgId, content, ts, seq,
                    cliMsgId);
        } catch (Throwable t) {
            Log.e(TAG, "archive receiver fail: " + t);
        }
    }

    /**
     * 查存档并把原文回给宿主进程。
     *
     * 查库在本进程（模块）里做，不阻塞宿主的 UI 线程；
     * 回发用普通广播（异步），宿主进程收到后自己回填 + 刷新。
     */
    private void handleRestore(Context context, Intent req) {
        try {
            final String key = req.getStringExtra("msgId");
            if (key == null || key.length() == 0) {
                return;
            }
            final String senderPkg = req.getStringExtra("replyTo");
            // 后台查库，不阻塞广播分发线程
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String content = MessageArchive.readByKey(context, key);
                        if (content == null || content.length() == 0) {
                            return;     // 存档里也没有，不回（宿主维持原样）
                        }
                        android.content.Intent ret = new android.content.Intent(ACTION_RET_RESTORE);
                        ret.putExtra("msgId", key);
                        ret.putExtra("content", content);
                        // 只指定包，不指定类 —— Zalo 里没有 RestoreReceiver 这个类，
                        // 用 setClassName 的话广播会发不出去（实测一直收不到）。
                        // Zalo 进程里是动态注册的 receiver，按包投递即可。
                        if (senderPkg != null && senderPkg.length() > 0) {
                            ret.setPackage(senderPkg);
                        } else {
                            ret.setPackage("com.zing.zalo");
                        }
                        context.sendBroadcast(ret);
                        Log.i(TAG, "restore reply: key=" + key + " len=" + content.length());
                    } catch (Throwable t) {
                        Log.w(TAG, "restore reply fail: " + t);
                    }
                }
            }, "zalocn-restore").start();
        } catch (Throwable t) {
            Log.w(TAG, "handleRestore fail: " + t);
        }
    }

    /** 只放行 Zalo 宿主进程（以及本进程 / root）。 */
    private boolean trusted() {
        int uid = -1;
        try {
            java.lang.reflect.Method m = BroadcastReceiver.class.getMethod("getSentFromUid");
            Object v = m.invoke(this);
            if (v instanceof Integer) {
                uid = ((Integer) v).intValue();
            }
        } catch (Throwable t) {
            uid = -1;
        }
        if (uid < 0) {
            return true;    // 老系统拿不到发送方，放行（数据只进本模块私有库）
        }
        if (uid == 0 || uid == android.os.Process.myUid()) {
            return true;
        }
        try {
            String[] pkgs = this.ctx == null ? null
                    : this.ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                for (int i = 0; i < pkgs.length; i++) {
                    if (HOST_PKG.equals(pkgs[i])) {
                        return true;
                    }
                }
            }
            Log.w(TAG, "archive reject uid=" + uid + " pkg not " + HOST_PKG);
        } catch (Throwable t) {
            Log.w(TAG, "archive uid lookup fail: " + t);
        }
        return false;
    }
}
