package com.translationandroid.ipc;

import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Process;
import android.util.Log;
import com.translationcore.policy.CallerIdentityPolicy;

/**
 * Hardened config IPC helper.
 * Rejects unknown broadcast sender UIDs (< 0) and enables BroadcastOptions identity sharing on API 34+.
 */
public final class SecureConfigIpc {
  private static final String TAG = "FASTTR-IPC";

  private SecureConfigIpc() {}

  public static Bundle createIdentitySharedBroadcastOptions() {
    if (Build.VERSION.SDK_INT >= 34) {
      try {
        return BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle();
      } catch (Throwable t) {
        Log.w(TAG, "shareIdentity options unavailable: " + t.getClass().getSimpleName());
      }
    }
    return null;
  }

  /**
   * Drop-in static wrapper matching Context.sendBroadcast(Intent) plus receiver-identity sharing
   * on Android 14+ so receivers enforcing isTrustedBroadcastSender accept the message.
   */
  public static void sendBroadcastWithIdentity(Context context, Intent intent) {
    if (context == null || intent == null) {
      return;
    }
    if (Build.VERSION.SDK_INT >= 34) {
      Bundle options = createIdentitySharedBroadcastOptions();
      if (options != null) {
        context.sendBroadcast(intent, null, options);
        return;
      }
    }
    context.sendBroadcast(intent);
  }

  /**
   * Drop-in static wrapper matching Context.sendOrderedBroadcast(Intent, String, BroadcastReceiver,
   * Handler, int, String, Bundle) plus receiver-identity sharing on Android 14+.
   */
  public static void sendOrderedBroadcastWithIdentity(
      Context context,
      Intent intent,
      String receiverPermission,
      BroadcastReceiver resultReceiver,
      Handler scheduler,
      int initialCode,
      String initialData,
      Bundle initialExtras) {
    if (context == null || intent == null) {
      return;
    }
    if (Build.VERSION.SDK_INT >= 34) {
      Bundle options = createIdentitySharedBroadcastOptions();
      context.sendOrderedBroadcast(
          intent, receiverPermission, options, resultReceiver, scheduler, initialCode, initialData, initialExtras);
      return;
    }
    context.sendOrderedBroadcast(
        intent, receiverPermission, resultReceiver, scheduler, initialCode, initialData, initialExtras);
  }

  public static int resolveSentFromUid(BroadcastReceiver receiver) {
    if (receiver == null) {
      return -1;
    }
    if (Build.VERSION.SDK_INT >= 34) {
      try {
        return receiver.getSentFromUid();
      } catch (Throwable t) {
        return -1;
      }
    }
    try {
      Object val = BroadcastReceiver.class.getMethod("getSentFromUid").invoke(receiver);
      return val instanceof Integer ? (Integer) val : -1;
    } catch (Throwable ignored) {
      return -1;
    }
  }

  public static boolean isTrustedBroadcastSender(
      BroadcastReceiver receiver, Context context, String expectedHostPackage) {
    int sentFromUid = resolveSentFromUid(receiver);
    boolean lookupFailed = false;
    String[] packages = null;
    if (sentFromUid > 0 && sentFromUid != Process.myUid()) {
      try {
        packages = context == null ? null : context.getPackageManager().getPackagesForUid(sentFromUid);
      } catch (Throwable t) {
        lookupFailed = true;
      }
    }
    CallerIdentityPolicy.Decision decision = CallerIdentityPolicy.evaluateBroadcastSender(
        sentFromUid, Process.myUid(), packages, expectedHostPackage, lookupFailed);
    boolean allowed = CallerIdentityPolicy.isAllowed(decision);
    if (!allowed) {
      Log.w(TAG, "reject broadcast sender uid=" + sentFromUid + " decision=" + decision + " expected=" + expectedHostPackage);
    }
    return allowed;
  }

  public static boolean isTrustedProviderCaller(
      int callingUid, Context context, String expectedHostPackage) {
    boolean lookupFailed = false;
    String[] packages = null;
    if (callingUid > 0 && callingUid != CallerIdentityPolicy.SYSTEM_UID && callingUid != Process.myUid()) {
      try {
        packages = context == null ? null : context.getPackageManager().getPackagesForUid(callingUid);
      } catch (Throwable t) {
        lookupFailed = true;
      }
    }
    CallerIdentityPolicy.Decision decision = CallerIdentityPolicy.evaluateProviderCaller(
        callingUid, Process.myUid(), packages, expectedHostPackage, lookupFailed);
    boolean allowed = CallerIdentityPolicy.isAllowed(decision);
    if (!allowed) {
      Log.w(TAG, "reject provider caller uid=" + callingUid + " decision=" + decision + " expected=" + expectedHostPackage);
    }
    return allowed;
  }
}
