package com.zalocn;

import android.content.Context;
import com.translationandroid.compat.LegacyGateway;

/** Delegates directly to shared AndroidNetworkMonitor without binding process to a stale Network. */
public final class NetBind {
  private NetBind() {}

  public static boolean bind(Context context) {
    return LegacyGateway.prepareNetwork(context);
  }
}
