package com.translationandroid.network;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import com.translationcore.model.NetworkSnapshot;
import com.translationcore.port.Clock;
import java.lang.ref.WeakReference;

/** Captures current Android network metadata without claiming root-level UID routing proof. */
public final class AndroidNetworkMonitor {
  private final Clock clock;
  private volatile WeakReference<Context> contextRef = new WeakReference<>(null);

  public AndroidNetworkMonitor() {
    this(Clock.SYSTEM);
  }

  public AndroidNetworkMonitor(Clock clock) {
    this.clock = clock == null ? Clock.SYSTEM : clock;
  }

  public boolean remember(Context ctx) {
    if (ctx == null) {
      return false;
    }
    Context app = ctx.getApplicationContext();
    contextRef = new WeakReference<>(app == null ? ctx : app);
    return true;
  }

  public Context context() {
    Context ctx = contextRef.get();
    if (ctx != null) {
      return ctx;
    }
    try {
      Object app = Class.forName("android.app.ActivityThread")
          .getMethod("currentApplication")
          .invoke(null);
      if (app instanceof Context) {
        remember((Context) app);
        return (Context) app;
      }
    } catch (Throwable ignored) {
    }
    return null;
  }

  public NetworkSnapshot snapshot() {
    try {
      Context ctx = context();
      if (ctx == null) {
        return NetworkSnapshot.UNKNOWN;
      }
      ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
      if (cm == null) {
        return NetworkSnapshot.UNKNOWN;
      }
      Network active = cm.getActiveNetwork();
      NetworkCapabilities activeCap = active == null ? null : cm.getNetworkCapabilities(active);
      boolean cellular = activeCap != null && activeCap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
      boolean metered = activeCap != null && !activeCap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
      StringBuilder fp = new StringBuilder("active=").append(active);
      for (Network n : cm.getAllNetworks()) {
        NetworkCapabilities cap = cm.getNetworkCapabilities(n);
        if (cap == null
            || !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            || !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
          continue;
        }
        fp.append(';').append(n).append(cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi" : "cell");
      }
      return new NetworkSnapshot(fp.toString(), cellular, metered, clock.nanoTime());
    } catch (Throwable ignored) {
      return NetworkSnapshot.UNKNOWN;
    }
  }
}
