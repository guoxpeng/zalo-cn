package com.zalocn;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

/* JADX INFO: loaded from: classes2.dex */
public class ArchiveNotificationListener extends NotificationListenerService {
    private static final String HOST_PKG = "com.zing.zalo";
    private static final String TAG = "ZALO-ZH";

    @Override // android.service.notification.NotificationListenerService
    public void onListenerConnected() {
        super.onListenerConnected();
        Log.i(TAG, "archive listener connected");
    }

    @Override // android.service.notification.NotificationListenerService
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        Log.w(TAG, "archive listener disconnected");
    }

    @Override // android.service.notification.NotificationListenerService
    public void onNotificationPosted(StatusBarNotification statusBarNotification) {
        Notification notification;
        Bundle bundle;
        if (statusBarNotification == null) {
            return;
        }
        try {
            if (!HOST_PKG.equals(statusBarNotification.getPackageName()) || (notification = statusBarNotification.getNotification()) == null || (bundle = notification.extras) == null) {
                return;
            }
            CharSequence charSequence = bundle.getCharSequence("android.title");
            CharSequence charSequence2 = bundle.getCharSequence("android.text");
            if (charSequence2 == null) {
                charSequence2 = bundle.getCharSequence("android.bigText");
            }
            if (charSequence2 == null) {
                return;
            }
            String strTrim = charSequence2.toString().trim();
            if (strTrim.length() == 0) {
                return;
            }
            long postTime = statusBarNotification.getPostTime();
            String str = "notify|" + postTime + "|" + strTrim.length() + "|" + safeHead(strTrim);
            String string = charSequence == null ? "" : charSequence.toString();
            MessageArchive.save(getApplicationContext(), string, string, "notify", str, strTrim, postTime);
            Log.i(TAG, "archive via notify: thread=" + string + " len=" + strTrim.length());
        } catch (Throwable th) {
            Log.w(TAG, "archive notify fail: " + th);
        }
    }

    private static String safeHead(String str) {
        if (str == null) {
            return "";
        }
        return str.length() > 32 ? str.substring(0, 32) : str;
    }

    @Override // android.service.notification.NotificationListenerService
    public void onNotificationRemoved(StatusBarNotification statusBarNotification) {
    }
}
