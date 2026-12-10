package com.zalocn;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * [WXFY同步] 跟随系统亮暗模式的自绘弹窗。
 * 不用 AlertDialog：系统 dialog 主题与应用主题不一致时会出现白底暗字（暗色模式看不清）。
 */
public final class ThemedDialog {

    private ThemedDialog() {
    }

    /** 颜色提供者：Zalo 设置页已有 cCard/cText/cText2/cBorder2/cAccent，这里抽象出来复用。 */
    public interface Palette {
        int card();

        int text();

        int text2();

        int border2();

        int accent();
    }

    /** 文本输入回调（不用 java.util.function，避免 desugar 依赖）。 */
    public interface TextCallback {
        void onText(String text);
    }

    /**
     * 两按钮确认弹窗（不带 Palette，由调用方自备配色时用带 Palette 的重载）。
     *
     * 保留这个重载是为了与 WXFY 的 com.weixinfy.ui.ThemedDialog 保持同一套 API。
     */
    public static void confirm(final Context ctx,
                               final String title,
                               final String message,
                               final String okText,
                               final Runnable onOk,
                               final String cancelText,
                               final Runnable onCancel) {
        if (ctx == null) {
            return;
        }
        confirm(ctx, defaultPalette(ctx), title, message, okText, onOk, cancelText, onCancel);
    }

    /** 默认配色：跟随系统亮暗，取 ZALOCN 的统一色板。 */
    public static Palette defaultPalette(final Context ctx) {
        return new Palette() {
            public int card() {
                return Colors.card(ctx);
            }

            public int text() {
                return Colors.text(ctx);
            }

            public int text2() {
                return Colors.text2(ctx);
            }

            public int border2() {
                return Colors.border2(ctx);
            }

            public int accent() {
                return Colors.accent(ctx);
            }
        };
    }

    /**
     * 两按钮确认弹窗（无输入框）。
     */
    public static void confirm(Context ctx, Palette pal,
                               String title, String message,
                               String okText, final Runnable onOk,
                               String cancelText, final Runnable onCancel) {
        if (ctx == null || pal == null) {
            return;
        }
        try {
            final Dialog dlg = new Dialog(ctx);
            dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

            LinearLayout root = shell(ctx, pal);
            root.addView(titleView(ctx, pal, title));

            // 正文放 ScrollView：确认弹窗里常有很长的内容（如 API 地址），
            // 不加滚动会撑破屏幕、按钮被挤出可视区。
            ScrollView scroll = new ScrollView(ctx);
            scroll.setBackgroundColor(Color.TRANSPARENT);
            TextView tvMsg = new TextView(ctx);
            tvMsg.setText(message);
            tvMsg.setTextSize(15f);
            tvMsg.setTextColor(pal.text2());
            tvMsg.setLineSpacing(dp(ctx, 3), 1f);
            tvMsg.setPadding(0, dp(ctx, 12), 0, 0);
            scroll.addView(tvMsg, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            msgLp.topMargin = dp(ctx, 2);
            root.addView(scroll, msgLp);

            root.addView(buttonRow(ctx, pal,
                    cancelText, false, new Runnable() {
                        public void run() {
                            dlg.dismiss();
                            if (onCancel != null) onCancel.run();
                        }
                    },
                    okText, true, new Runnable() {
                        public void run() {
                            dlg.dismiss();
                            if (onOk != null) onOk.run();
                        }
                    }));

            show(ctx, dlg, root);
        } catch (Throwable t) {
            android.util.Log.e("ZALO-ZH", "ThemedDialog fail: " + t);
        }
    }

    /**
     * 带输入框的单按钮弹窗（改模板名用）。
     *
     * @param initialText 输入框初始文字
     * @param hint        输入框提示
     * @param onOk        确认回调，参数是输入框当前文字
     */
    public static void prompt(Context ctx, Palette pal,
                              String title, String initialText, String hint,
                              String okText, final TextCallback onOk) {
        if (ctx == null || pal == null) {
            return;
        }
        try {
            final Dialog dlg = new Dialog(ctx);
            dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

            LinearLayout root = shell(ctx, pal);
            root.addView(titleView(ctx, pal, title));

            final EditText et = new EditText(ctx);
            et.setText(initialText == null ? "" : initialText);
            et.setTextSize(16f);
            et.setTextColor(pal.text());
            et.setHint(hint);
            et.setHintTextColor(pal.text2());
            et.setSingleLine(true);
            et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
            GradientDrawable etBg = new GradientDrawable();
            etBg.setShape(GradientDrawable.RECTANGLE);
            etBg.setColor(pal.card());
            etBg.setStroke(dp(ctx, 1), pal.border2());
            etBg.setCornerRadius(dp(ctx, 10));
            et.setBackground(etBg);
            et.setSelection(et.getText().length());

            LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            etLp.topMargin = dp(ctx, 14);
            root.addView(et, etLp);

            root.addView(buttonRow(ctx, pal,
                    "取消", false, new Runnable() {
                        public void run() {
                            dlg.dismiss();
                        }
                    },
                    okText, true, new Runnable() {
                        public void run() {
                            dlg.dismiss();
                            if (onOk != null) onOk.onText(et.getText().toString().trim());
                        }
                    }));

            show(ctx, dlg, root);
        } catch (Throwable t) {
            android.util.Log.e("ZALO-ZH", "ThemedDialog prompt fail: " + t);
        }
    }

    // ---------------- 内部实现 ----------------

    private static LinearLayout shell(Context ctx, Palette pal) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(ctx, 22), dp(ctx, 18), dp(ctx, 22), dp(ctx, 14));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(pal.card());
        bg.setCornerRadius(dp(ctx, 18));
        root.setBackground(bg);
        return root;
    }

    private static TextView titleView(Context ctx, Palette pal, String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(19f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(pal.text());
        tv.setGravity(Gravity.START);
        return tv;
    }

    private static LinearLayout buttonRow(Context ctx, Palette pal,
                                         String leftText, boolean leftPrimary,
                                         final Runnable leftAction,
                                         String rightText, boolean rightPrimary,
                                         final Runnable rightAction) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(ctx, 16);

        TextView btnL = makeButton(ctx, leftText, leftPrimary, pal);
        TextView btnR = makeButton(ctx, rightText, rightPrimary, pal);
        btnL.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                leftAction.run();
            }
        });
        btnR.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                rightAction.run();
            }
        });
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.leftMargin = dp(ctx, 8);
        row.addView(btnL, btnLp);
        row.addView(btnR, btnLp);
        row.setLayoutParams(rowLp);
        return row;
    }

    private static TextView makeButton(Context ctx, String text, boolean primary, Palette pal) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(15f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(primary ? onColor(pal.accent()) : pal.text2());
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 22), 0, dp(ctx, 22), 0);
        tv.setMinWidth(dp(ctx, 96));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(ctx, 22));
        if (primary) {
            g.setColor(pal.accent());
            g.setStroke(0, pal.accent());
        } else {
            g.setColor(Color.TRANSPARENT);
            g.setStroke(dp(ctx, 1), pal.border2());
        }
        tv.setBackground(g);
        tv.setClickable(true);
        return tv;
    }

    private static void show(Context ctx, Dialog dlg, View root) {
        dlg.setContentView(root);
        android.view.Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(dialogWidth(ctx), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
        if (w != null) {
            w.setLayout(dialogWidth(ctx), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /**
     * 弹窗宽度：屏幕宽减去左右各 28dp 边距，最小 260dp。
     * 不能写死 320dp —— 小屏或大字体缩放下会超出屏幕边界。
     */
    private static int dialogWidth(Context ctx) {
        int screen = ctx.getResources().getDisplayMetrics().widthPixels;
        int w = screen - dp(ctx, 56);
        int min = dp(ctx, 260);
        if (w < min) {
            w = min;
        }
        return w;
    }

    /** 按底色亮度选前景色：深底用白字，浅底用近黑字。 */
    private static int onColor(int bg) {
        int r = Color.red(bg);
        int g = Color.green(bg);
        int b = Color.blue(bg);
        int lum = (r * 29 + g * 150 + b * 77) / 1000;
        return lum >= 140 ? 0xFF202020 : Color.WHITE;
    }

    private static int dp(Context ctx, float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }
}
