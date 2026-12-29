package com.zalocn;

import android.util.Log;

/* JADX INFO: loaded from: classes2.dex */
public final class ModLog {
    private ModLog() {
    }

    static void i(String str, String str2) {
        try {
            Log.i(str, str2);
        } catch (Throwable th) {
        }
    }

    static void w(String str, String str2) {
        try {
            Log.w(str, str2);
        } catch (Throwable th) {
        }
    }

    static void e(String str, String str2) {
        try {
            Log.e(str, str2);
        } catch (Throwable th) {
        }
    }

    static void d(String str, String str2) {
        try {
            Log.d(str, str2);
        } catch (Throwable th) {
        }
    }
}
