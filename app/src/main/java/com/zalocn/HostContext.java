package com.zalocn;

import android.content.Context;

/* JADX INFO: loaded from: classes2.dex */
final class HostContext {
    private static volatile Context ctx;

    private HostContext() {
    }

    static void set(Context context) {
        if (context != null) {
            ctx = context;
        }
    }

    static Context get() {
        Context context = ctx;
        if (context != null) {
            return context;
        }
        try {
            Object objInvoke = Class.forName("android.app.ActivityThread").getMethod("currentApplication", new Class[0]).invoke(null, new Object[0]);
            if (objInvoke instanceof Context) {
                ctx = (Context) objInvoke;
                return ctx;
            }
        } catch (Throwable th) {
        }
        return null;
    }
}
