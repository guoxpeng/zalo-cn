package com.zalocn;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;

/**
 * 主题化下拉适配器：WXFY 与 ZALOCN 共用同一份实现。
 *
 * 【为什么必须自绘】
 *   系统 ArrayAdapter 的下拉项用的是系统主题色。在暗色模式下：
 *     · 弹出的选项背景被系统渲染成深色
 *     · 但宿主 SettingsActivity$13.getDropDownView 里把文字硬编码成 "#222222"（近黑）
 *   → 深底 + 近黑字 = 什么都看不见（用户实测反馈）。
 *
 *   所以两个模块的下拉都必须自绘：文字取主题色、背景取页面底色。
 *
 * 【与 WXFY 的关系】
 *   与 com.weixinfy.ThemedSpinnerAdapter 是同一套实现（逐字节相同），
 *   唯一差异是取色入口：
 *     · 本模块：Colors.card()/text()/bg()
 *     · WXFY  ：ThemeBridge.card()/text()/pageBg()（反射宿主 Ui$Theme）
 *
 * 【为什么 ZALOCN 侧原本没问题】
 *   ZALOCN 的设置页是纯 Java 自写，dropdownAdapter 里已经用了 cText()/cBg()，
 *   但仍统一抽到这里，保证两边行为完全一致、后续维护只改一处。
 */
public class ThemedSpinnerAdapter extends ArrayAdapter<String> {

    private final Context ctx;

    public ThemedSpinnerAdapter(Context ctx, String[] items) {
        super(ctx, android.R.layout.simple_spinner_item, items);
        this.ctx = ctx;
    }

    /**
     * 收起的选中项：只改文字颜色（布局用系统 simple_spinner_item，保持原样）。
     */
    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        TextView tv = (TextView) super.getView(position, convertView, parent);
        tv.setTextColor(Colors.text(ctx));
        return tv;
    }

    /**
     * 弹出的选项：自绘。
     * 16sp 字 + 左右 16dp/上下 12dp 内边距（比系统默认宽，好点不容易误触），
     * 文字与背景都跟随系统亮暗。
     */
    @Override
    public View getDropDownView(int position, View convertView, ViewGroup parent) {
        TextView tv = new TextView(ctx);
        tv.setText(getItem(position));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setTextColor(Colors.text(ctx));
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        tv.setBackgroundColor(Colors.bg(ctx));
        return tv;
    }

    private int dp(int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }
}
