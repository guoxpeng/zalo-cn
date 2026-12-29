package com.zalocn;

import android.content.Context;

/* JADX INFO: loaded from: classes2.dex */
public final class Colors {
    public static final int D_ACCENT = -11756801;
    public static final int D_BG = -15592942;
    public static final int D_BORDER = -13421773;
    public static final int D_BORDER2 = -12303292;
    public static final int D_CARD = -14803426;
    public static final int D_HINT = -6381922;
    public static final int D_STATUS = -14013910;
    public static final int D_TEXT = -1250068;
    public static final int D_TEXT2 = -2434342;
    public static final int L_ACCENT = -16750337;
    public static final int L_BG = -657931;
    public static final int L_BORDER = -2039584;
    public static final int L_BORDER2 = -3355444;
    public static final int L_CARD = -1;
    public static final int L_HINT = -9079435;
    public static final int L_STATUS = -657931;
    public static final int L_TEXT = -14540254;
    public static final int L_TEXT2 = -13421773;

    private Colors() {
    }

    public static boolean isDark(Context context) {
        try {
            return (context.getResources().getConfiguration().uiMode & 48) == 32;
        } catch (Throwable th) {
            return false;
        }
    }

    public static int bg(Context context) {
        if (isDark(context)) {
            return D_BG;
        }
        return -657931;
    }

    public static int card(Context context) {
        if (isDark(context)) {
            return D_CARD;
        }
        return -1;
    }

    public static int border(Context context) {
        if (isDark(context)) {
            return -13421773;
        }
        return L_BORDER;
    }

    public static int border2(Context context) {
        return isDark(context) ? D_BORDER2 : L_BORDER2;
    }

    public static int text(Context context) {
        return isDark(context) ? D_TEXT : L_TEXT;
    }

    public static int text2(Context context) {
        if (isDark(context)) {
            return D_TEXT2;
        }
        return -13421773;
    }

    public static int hint(Context context) {
        return isDark(context) ? D_HINT : L_HINT;
    }

    public static int status(Context context) {
        if (isDark(context)) {
            return D_STATUS;
        }
        return -657931;
    }

    public static int accent(Context context) {
        return isDark(context) ? D_ACCENT : L_ACCENT;
    }
}
