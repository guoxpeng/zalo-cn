package com.zalocn;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/* JADX INFO: loaded from: classes2.dex */
public final class ThemedDialog {

    public interface Palette {
        int accent();

        int border2();

        int card();

        int text();

        int text2();
    }

    public interface TextCallback {
        void onText(String str);
    }

    private ThemedDialog() {
    }

    public static void confirm(Context context, String str, String str2, String str3, Runnable runnable, String str4, Runnable runnable2) {
        if (context == null) {
            return;
        }
        confirm(context, defaultPalette(context), str, str2, str3, runnable, str4, runnable2);
    }

    public static Palette defaultPalette(final Context context) {
        return new Palette() { // from class: com.zalocn.ThemedDialog.1
            @Override // com.zalocn.ThemedDialog.Palette
            public int card() {
                return Colors.card(context);
            }

            @Override // com.zalocn.ThemedDialog.Palette
            public int text() {
                return Colors.text(context);
            }

            @Override // com.zalocn.ThemedDialog.Palette
            public int text2() {
                return Colors.text2(context);
            }

            @Override // com.zalocn.ThemedDialog.Palette
            public int border2() {
                return Colors.border2(context);
            }

            @Override // com.zalocn.ThemedDialog.Palette
            public int accent() {
                return Colors.accent(context);
            }
        };
    }

    public static void confirm(Context context, Palette palette, String str, String str2, String str3, final Runnable runnable, String str4, final Runnable runnable2) {
        if (context == null || palette == null) {
            return;
        }
        try {
            final Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(1);
            LinearLayout linearLayoutShell = shell(context, palette);
            linearLayoutShell.addView(titleView(context, palette, str));
            ScrollView scrollView = new ScrollView(context);
            scrollView.setBackgroundColor(0);
            TextView textView = new TextView(context);
            textView.setText(str2);
            textView.setTextSize(15.0f);
            textView.setTextColor(palette.text2());
            textView.setLineSpacing(dp(context, 3.0f), 1.0f);
            textView.setPadding(0, dp(context, 12.0f), 0, 0);
            scrollView.addView(textView, new FrameLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
            layoutParams.topMargin = dp(context, 2.0f);
            linearLayoutShell.addView(scrollView, layoutParams);
            linearLayoutShell.addView(buttonRow(context, palette, str4, false, new Runnable() { // from class: com.zalocn.ThemedDialog.2
                @Override // java.lang.Runnable
                public void run() {
                    dialog.dismiss();
                    if (runnable2 != null) {
                        runnable2.run();
                    }
                }
            }, str3, true, new Runnable() { // from class: com.zalocn.ThemedDialog.3
                @Override // java.lang.Runnable
                public void run() {
                    dialog.dismiss();
                    if (runnable != null) {
                        runnable.run();
                    }
                }
            }));
            show(context, dialog, linearLayoutShell);
        } catch (Throwable th) {
            Log.e("ZALO-ZH", "ThemedDialog fail: " + th);
        }
    }

    public static void prompt(Context context, Palette palette, String str, String str2, String str3, String str4, final TextCallback textCallback) {
        if (context == null || palette == null) {
            return;
        }
        try {
            final Dialog dialog = new Dialog(context);
            dialog.requestWindowFeature(1);
            LinearLayout linearLayoutShell = shell(context, palette);
            linearLayoutShell.addView(titleView(context, palette, str));
            final EditText editText = new EditText(context);
            editText.setText(str2 == null ? "" : str2);
            editText.setTextSize(16.0f);
            editText.setTextColor(palette.text());
            editText.setHint(str3);
            editText.setHintTextColor(palette.text2());
            editText.setSingleLine(true);
            editText.setPadding(dp(context, 12.0f), dp(context, 10.0f), dp(context, 12.0f), dp(context, 10.0f));
            GradientDrawable gradientDrawable = new GradientDrawable();
            gradientDrawable.setShape(0);
            gradientDrawable.setColor(palette.card());
            gradientDrawable.setStroke(dp(context, 1.0f), palette.border2());
            gradientDrawable.setCornerRadius(dp(context, 10.0f));
            editText.setBackground(gradientDrawable);
            editText.setSelection(editText.getText().length());
            LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
            layoutParams.topMargin = dp(context, 14.0f);
            linearLayoutShell.addView(editText, layoutParams);
            linearLayoutShell.addView(buttonRow(context, palette, "取消", false, new Runnable() { // from class: com.zalocn.ThemedDialog.4
                @Override // java.lang.Runnable
                public void run() {
                    dialog.dismiss();
                }
            }, str4, true, new Runnable() { // from class: com.zalocn.ThemedDialog.5
                @Override // java.lang.Runnable
                public void run() {
                    dialog.dismiss();
                    if (textCallback != null) {
                        textCallback.onText(editText.getText().toString().trim());
                    }
                }
            }));
            show(context, dialog, linearLayoutShell);
        } catch (Throwable th) {
            Log.e("ZALO-ZH", "ThemedDialog prompt fail: " + th);
        }
    }

    private static LinearLayout shell(Context context, Palette palette) {
        LinearLayout linearLayout = new LinearLayout(context);
        linearLayout.setOrientation(1);
        linearLayout.setPadding(dp(context, 22.0f), dp(context, 18.0f), dp(context, 22.0f), dp(context, 14.0f));
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setShape(0);
        gradientDrawable.setColor(palette.card());
        gradientDrawable.setCornerRadius(dp(context, 18.0f));
        linearLayout.setBackground(gradientDrawable);
        return linearLayout;
    }

    private static TextView titleView(Context context, Palette palette, String str) {
        TextView textView = new TextView(context);
        textView.setText(str);
        textView.setTextSize(19.0f);
        textView.setTypeface(Typeface.DEFAULT_BOLD);
        textView.setTextColor(palette.text());
        textView.setGravity(8388611);
        return textView;
    }

    private static LinearLayout buttonRow(Context context, Palette palette, String str, boolean z, final Runnable runnable, String str2, boolean z2, final Runnable runnable2) {
        LinearLayout linearLayout = new LinearLayout(context);
        linearLayout.setOrientation(0);
        linearLayout.setGravity(8388629);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.topMargin = dp(context, 16.0f);
        TextView textViewMakeButton = makeButton(context, str, z, palette);
        TextView textViewMakeButton2 = makeButton(context, str2, z2, palette);
        textViewMakeButton.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.ThemedDialog.6
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                runnable.run();
            }
        });
        textViewMakeButton2.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.ThemedDialog.7
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                runnable2.run();
            }
        });
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(-2, -2);
        layoutParams2.leftMargin = dp(context, 8.0f);
        linearLayout.addView(textViewMakeButton, layoutParams2);
        linearLayout.addView(textViewMakeButton2, layoutParams2);
        linearLayout.setLayoutParams(layoutParams);
        return linearLayout;
    }

    private static TextView makeButton(Context context, String str, boolean z, Palette palette) {
        TextView textView = new TextView(context);
        textView.setText(str);
        textView.setTextSize(15.0f);
        textView.setTypeface(Typeface.DEFAULT_BOLD);
        textView.setTextColor(z ? onColor(palette.accent()) : palette.text2());
        textView.setGravity(17);
        textView.setPadding(dp(context, 22.0f), 0, dp(context, 22.0f), 0);
        textView.setMinWidth(dp(context, 96.0f));
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setShape(0);
        gradientDrawable.setCornerRadius(dp(context, 22.0f));
        if (z) {
            gradientDrawable.setColor(palette.accent());
            gradientDrawable.setStroke(0, palette.accent());
        } else {
            gradientDrawable.setColor(0);
            gradientDrawable.setStroke(dp(context, 1.0f), palette.border2());
        }
        textView.setBackground(gradientDrawable);
        textView.setClickable(true);
        return textView;
    }

    private static void show(Context context, Dialog dialog, View view) {
        dialog.setContentView(view);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(0));
            window.setLayout(dialogWidth(context), -2);
        }
        dialog.show();
        if (window != null) {
            window.setLayout(dialogWidth(context), -2);
        }
    }

    private static int dialogWidth(Context context) {
        int iDp = context.getResources().getDisplayMetrics().widthPixels - dp(context, 56.0f);
        int iDp2 = dp(context, 260.0f);
        if (iDp < iDp2) {
            return iDp2;
        }
        return iDp;
    }

    private static int onColor(int i) {
        return (((Color.red(i) * 29) + (Color.green(i) * 150)) + (Color.blue(i) * 77)) / 1000 >= 140 ? -14671840 : -1;
    }

    private static int dp(Context context, float f) {
        return (int) ((f * context.getResources().getDisplayMetrics().density) + 0.5f);
    }
}
