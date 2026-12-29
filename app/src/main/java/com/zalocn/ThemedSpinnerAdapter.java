package com.zalocn;

import android.R;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;

/* JADX INFO: loaded from: classes2.dex */
public class ThemedSpinnerAdapter extends ArrayAdapter<String> {
    private final Context ctx;

    public ThemedSpinnerAdapter(Context context, String[] strArr) {
        super(context, R.layout.simple_spinner_item, strArr);
        this.ctx = context;
    }

    @Override // android.widget.ArrayAdapter, android.widget.Adapter
    public View getView(int i, View view, ViewGroup viewGroup) {
        TextView textView = (TextView) super.getView(i, view, viewGroup);
        textView.setTextColor(Colors.text(this.ctx));
        return textView;
    }

    @Override // android.widget.ArrayAdapter, android.widget.BaseAdapter, android.widget.SpinnerAdapter
    public View getDropDownView(int i, View view, ViewGroup viewGroup) {
        TextView textView = new TextView(this.ctx);
        textView.setText(getItem(i));
        textView.setTextSize(2, 16.0f);
        textView.setTextColor(Colors.text(this.ctx));
        textView.setPadding(dp(16), dp(12), dp(16), dp(12));
        textView.setBackgroundColor(Colors.bg(this.ctx));
        return textView;
    }

    private int dp(int i) {
        return (int) ((i * this.ctx.getResources().getDisplayMetrics().density) + 0.5f);
    }
}
