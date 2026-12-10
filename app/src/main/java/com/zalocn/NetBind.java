package com.zalocn;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkRequest;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** [WXFY同步] 绑定 NOT_VPN 蜂窝网络：蜂窝下默认网络被 VPN 接管时，国内 API 不通。 */
public final class NetBind {
    private static final String TAG = "ZALO-ZH";
    private static volatile Network bound;

    private NetBind() {}

    /** 同步申请并绑定 NOT_VPN 网络，最多等 2.5 秒；成功返回 true。 */
    public static boolean bind(Context ctx) {
        try {
            if (bound != null) {
                ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                cm.bindProcessToNetwork(bound);
                return true;
            }
            final ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build();
            final Object lock = new Object();
            final Network[] out = new Network[1];
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                public void onAvailable(Network n) {
                    synchronized (lock) { out[0] = n; lock.notifyAll(); }
                }
            };
            Handler h = new Handler(Looper.getMainLooper());
            cm.registerNetworkCallback(req, cb, h);
            synchronized (lock) {
                try { lock.wait(2500); } catch (InterruptedException ignored) {}
            }
            if (out[0] != null) {
                bound = out[0];
                cm.bindProcessToNetwork(bound);
                Log.i(TAG, "NetBind: bound NOT_VPN cellular " + bound);
                return true;
            }
            cm.unregisterNetworkCallback(cb);
            Log.w(TAG, "NetBind: no NOT_VPN cellular, keep default");
        } catch (Throwable t) {
            Log.w(TAG, "NetBind fail: " + t);
        }
        return false;
    }
}
