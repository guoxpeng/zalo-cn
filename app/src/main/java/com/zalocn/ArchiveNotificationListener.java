package com.zalocn;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

/**
 * 消息存档（通知监听通道）。
 *
 * 【为什么需要它 —— 补渲染捕获的缺口】
 *   渲染捕获（MessageHook.onBeforeSetMessage）只在消息被显示时触发：
 *   你没打开那个会话 → 消息不渲染 → 撤回后就再也拿不到原文。
 *   通知监听是**到达即捕获**：Zalo 收到消息必发通知，我们在这条通知
 *   被撤回动作清理掉之前就把原文存下来。
 *
 * 【为什么这条通道账号最安全】
 *   本服务跑在**模块自己的进程**（com.zalocn），完全不进 Zalo 进程、
 *   不 hook 任何 Zalo 代码、不改任何网络行为。
 *   Zalo 对这条通道的存在毫无感知 —— 它只是系统在发通知，我们是系统
 *   通知监听器（Android 官方 API，用户手动授权）。
 *   对比：hook Zalo 内部需要随版本重适配，还有误 hook 的风险；
 *   通知监听连 Zalo 的类名都不用知道。
 *
 * 【为什么省电】
 *   被动接收，Zalo 发通知时系统才回调一次，没有轮询、没有后台扫描。
 *
 * 【局限 —— 诚实说明】
 *   1. 只能抓**产生了通知**的消息：
 *        · 静音/免打扰的会话可能不发通知
 *        · 你正在会话里时，Zalo 可能不发通知（此时由渲染捕获兜住）
 *      两个通道互补，合起来才覆盖全。
 *   2. 通知里没有消息 id（CliMsgId/GlbMsgId），去重键只能用
 *      「通知时间 + 内容」合成，同一条消息的重复通知会靠它去重。
 *   3. 撤回动作可能连带清掉通知 —— 所以必须在 onNotificationPosted
 *      **立刻**存，不能延后。
 *
 * 【授权】
 *   需要用户在「设置 → 通知访问」里手动开启本模块的开关。
 *   未授权时本服务根本不会被系统拉起，不影响其它功能。
 *
 * 【与 WXFY 的关系】
 *   WXFY 是输入法（没有会话通知可抓），本类 ZALOCN 专有。
 */
public class ArchiveNotificationListener extends NotificationListenerService {

    private static final String TAG = "ZALO-ZH";

    /** 只关心 Zalo 的通知。 */
    private static final String HOST_PKG = "com.zing.zalo";

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        Log.i(TAG, "archive listener connected");
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        Log.w(TAG, "archive listener disconnected");
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (sbn == null) {
                return;
            }
            if (!HOST_PKG.equals(sbn.getPackageName())) {
                return;     // 不是 Zalo 的通知，忽略
            }
            Notification n = sbn.getNotification();
            if (n == null) {
                return;
            }
            Bundle extras = n.extras;
            if (extras == null) {
                return;
            }

            // Zalo 文本消息通知的标准字段：
            //   EXTRA_TITLE  = 会话名（联系人/群名）
            //   EXTRA_TEXT   = 消息内容
            // 部分版本把内容放在 EXTRA_BIG_TEXT。
            CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
            if (text == null) {
                text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            }
            if (text == null) {
                return;     // 没有文本内容（比如纯图片通知），不存
            }
            String content = text.toString().trim();
            if (content.length() == 0) {
                return;
            }

            // 通知里没有消息 id，用「postTime + 内容长度 + 前 32 字」合成去重键。
            // 同一条消息的重复通知（如内容更新）会命中同一条，靠主键忽略。
            long postTime = sbn.getPostTime();
            String key = "notify|" + postTime + "|" + content.length()
                    + "|" + safeHead(content);

            // threadId 用会话名占位：通知里没有会话 uid。
            // 存档里仍然能看到「谁在什么时候说了什么」，这是撤回场景最需要的信息。
            String threadName = title == null ? "" : title.toString();

            // 通知里只有会话名（EXTRA_TITLE），没有会话 uid，threadId 用会话名占位
            MessageArchive.save(getApplicationContext(), threadName, threadName, "notify",
                    key, content, postTime);

            Log.i(TAG, "archive via notify: thread=" + threadName
                    + " len=" + content.length());
        } catch (Throwable t) {
            // 存档失败绝不影响通知本身
            Log.w(TAG, "archive notify fail: " + t);
        }
    }

    /** 取内容前若干字符做去重键的一部分（避免整条内容进 key）。 */
    private static String safeHead(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 32 ? s.substring(0, 32) : s;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        // 故意什么都不做：
        // 撤回动作会清掉通知，但我们的原文在 onNotificationPosted 时已经存了，
        // 这里删不得 —— 删了就等于把刚保住的原文又丢了。
    }
}
