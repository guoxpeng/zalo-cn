package com.zalocn;

import android.content.Context;
import android.content.res.Configuration;

/**
 * 统一色板：WXFY 与 ZALOCN 共用同一套颜色常量。
 *
 * 【为什么抽出来】
 *   之前两边的配色各写各的（ZALOCN 在 TranslateSettingsActivity 里是私有方法，
 *   WXFY 在 com.weixinfy.ui.Ui$Theme 的 smali 里），
 *   结果「界面统一化」只能靠人肉比对色值，很容易漏。
 *   抽成一份共享源码后，改一次两边同时生效。
 *
 * 【与 WXFY 的关系】
 *   对应 WXFY 的 com.weixinfy.ui.Ui.smali / Ui$Theme.smali 里的常量
 *   （那边是 smali，只能靠 patch.py 同步；这边是纯 Java，可直接共享）。
 *   标色值必须保持一致，否则两边界面又会走样。
 */
public final class Colors {

    private Colors() {
    }

    // ---- 亮色 ----
    public static final int L_BG      = 0xFFF5F5F5;  // 页面背景
    public static final int L_CARD    = 0xFFFFFFFF;  // 卡片/输入框/下拉外框底色
    public static final int L_BORDER  = 0xFFE0E0E0;  // 卡片边框
    public static final int L_BORDER2 = 0xFFCCCCCC;  // 输入框/按钮/状态框边框
    public static final int L_TEXT    = 0xFF222222;  // 标题文字
    public static final int L_TEXT2   = 0xFF333333;  // 次要文字/按钮字
    public static final int L_HINT    = 0xFF757575;  // 说明文字
    public static final int L_STATUS  = 0xFFF5F5F5;  // 状态框底色
    public static final int L_ACCENT  = 0xFF0068FF;  // 蓝色强调

    // ---- 暗色 ----
    public static final int D_BG      = 0xFF121212;
    public static final int D_CARD    = 0xFF1E1E1E;
    public static final int D_BORDER  = 0xFF333333;
    public static final int D_BORDER2 = 0xFF444444;
    public static final int D_TEXT    = 0xFFECECEC;
    public static final int D_TEXT2   = 0xFFDADADA;
    public static final int D_HINT    = 0xFF9E9E9E;
    public static final int D_STATUS  = 0xFF2A2A2A;
    public static final int D_ACCENT  = 0xFF4C9AFF;  // 暗色下稍亮

    /** 是否暗色模式。 */
    public static boolean isDark(Context ctx) {
        try {
            int mask = ctx.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            return mask == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int bg(Context ctx) {
        return isDark(ctx) ? D_BG : L_BG;
    }

    public static int card(Context ctx) {
        return isDark(ctx) ? D_CARD : L_CARD;
    }

    public static int border(Context ctx) {
        return isDark(ctx) ? D_BORDER : L_BORDER;
    }

    public static int border2(Context ctx) {
        return isDark(ctx) ? D_BORDER2 : L_BORDER2;
    }

    public static int text(Context ctx) {
        return isDark(ctx) ? D_TEXT : L_TEXT;
    }

    public static int text2(Context ctx) {
        return isDark(ctx) ? D_TEXT2 : L_TEXT2;
    }

    public static int hint(Context ctx) {
        return isDark(ctx) ? D_HINT : L_HINT;
    }

    public static int status(Context ctx) {
        return isDark(ctx) ? D_STATUS : L_STATUS;
    }

    public static int accent(Context ctx) {
        return isDark(ctx) ? D_ACCENT : L_ACCENT;
    }
}
