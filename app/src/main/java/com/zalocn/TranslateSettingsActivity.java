package com.zalocn;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.SpinnerAdapter;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/* JADX INFO: loaded from: classes2.dex */
public class TranslateSettingsActivity extends Activity {
    private static final int ACCENT = -11756801;
    private static final int D_BG = -15592942;
    private static final int D_BORDER = -13421773;
    private static final int D_BORDER2 = -12303292;
    private static final int D_CARD = -14803426;
    private static final int D_HINT = -6381922;
    private static final int D_STATUS = -14013910;
    private static final int D_TEXT = -1250068;
    private static final int D_TEXT2 = -2434342;
    private static final int L_BG = -657931;
    private static final int L_BORDER = -2039584;
    private static final int L_BORDER2 = -3355444;
    private static final int L_CARD = -1;
    private static final int L_HINT = -9079435;
    private static final int L_STATUS = -657931;
    private static final int L_TEXT = -14540254;
    private static final int L_TEXT2 = -13421773;
    private static final String NEW_PROFILE_ITEM = "＋ 新建 AI 配置";
    private int activeProfileIdx;
    private Button btnDeleteProfile;
    private Button btnRenameProfile;
    private Button btnSaveProfile;
    private Button btnTestApi;
    private CheckBox cbArchive;
    private CheckBox cbEnabled;
    private CheckBox cbInputKeepOriginal;
    private CheckBox cbUiLocalize;
    private EditText etApiKey;
    private EditText etBaseUrl;
    private EditText etCustomPrompt;
    private EditText etModel;
    private TranslateConfig lastCfg;
    private List<ModelProfile> profiles;
    private Spinner spOutgoingLang;
    private Spinner spProfile;
    private Spinner spTargetLang;
    private TextView tvStatus;
    private int bridgeStatusSeq;
    private boolean updatingProfileSpinner;
    private boolean dark = false;
    private final Handler autoSaveHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoSaveRunnable = new Runnable() { // from class: com.zalocn.TranslateSettingsActivity.1
        @Override // java.lang.Runnable
        public void run() {
            TranslateSettingsActivity.this.saveQuietly();
        }
    };

    private int cBg() {
        return Colors.bg(this);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public int cCard() {
        return Colors.card(this);
    }

    private int cBorder() {
        return Colors.border(this);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public int cBorder2() {
        return Colors.border2(this);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public int cText() {
        return Colors.text(this);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public int cText2() {
        return Colors.text2(this);
    }

    private int cHint() {
        return Colors.hint(this);
    }

    private int cStatus() {
        return Colors.status(this);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public int cAccent() {
        return Colors.accent(this);
    }

    private boolean isDarkMode() {
        try {
            return (getResources().getConfiguration().uiMode & 48) == 32;
        } catch (Throwable th) {
            return false;
        }
    }

    @Override // android.app.Activity
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        this.dark = isDarkMode();
        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(cBg());
        LinearLayout linearLayout = new LinearLayout(this);
        linearLayout.setOrientation(1);
        int iDp = dp(16);
        linearLayout.setPadding(iDp, iDp, iDp, iDp);
        scrollView.addView(linearLayout, new ViewGroup.LayoutParams(-1, -2));
        setContentView(scrollView);
        TextView textView = new TextView(this);
        textView.setText("Zalo中文增强模块 · 翻译设置");
        textView.setTextSize(2, 20.0f);
        textView.setTypeface(Typeface.DEFAULT_BOLD);
        textView.setTextColor(cText());
        textView.setPadding(0, 0, 0, dp(4));
        linearLayout.addView(textView);
        addHint(linearLayout, "看是收到的消息和 Zalo 系统汉化，说是发出去的消息；下面是引擎、提示词、调试。");
        addHint(linearLayout, "翻译走你自己填的大模型 API，密钥只发往你填的地址；收到的消息与上下文会发到该地址。");
        LinearLayout linearLayoutNewCard = newCard(linearLayout);
        addBigTitle(linearLayoutNewCard, "看");
        addHint(linearLayoutNewCard, "将您看到的信息翻译为需要的语言。");
        addSubLabel(linearLayoutNewCard, "默认译文语言");
        this.spTargetLang = new Spinner(this);
        int length = TranslateConfig.TARGET_LANGS.length;
        String[] strArr = new String[length];
        for (int i = 0; i < length; i++) {
            strArr[i] = TranslateConfig.TARGET_LANGS[i][1];
        }
        ArrayAdapter<String> arrayAdapterDropdownAdapter = dropdownAdapter(strArr);
        this.spTargetLang.setAdapter((SpinnerAdapter) arrayAdapterDropdownAdapter);
        linearLayoutNewCard.addView(borderedWrap(this.spTargetLang), new LinearLayout.LayoutParams(-1, -2));
        addHint(linearLayoutNewCard, "新消息立即按新语言翻；已显示的旧消息重进会话后重翻。");
        this.cbEnabled = addCheck(linearLayoutNewCard, "信息自动翻译");
        addHint(linearLayoutNewCard, "打开后，别人发来的消息会在原文下方多一行译文。");
        this.cbUiLocalize = addCheck(linearLayoutNewCard, "Zalo系统汉化");
        addHint(linearLayoutNewCard, "打开后，Zalo 的界面文字显示中文；关掉恢复越文原样。改完要强停 Zalo 再重开才生效；消息翻译不受影响。");
        this.cbArchive = addCheck(linearLayoutNewCard, "撤回信息抓取");
        addHint(linearLayoutNewCard, "打开后，收到的消息先存一份到模块自己的数据里。对方撤回时 Zalo 会清掉原文，但这里仍能看到；关掉则不再新增存档（已有存档保留）。存档在「调试 → 消息存档」查看。");
        LinearLayout linearLayoutNewCard2 = newCard(linearLayout);
        addBigTitle(linearLayoutNewCard2, "说");
        addHint(linearLayoutNewCard2, "将您发送的内容翻译为其他语言（输入框触发）。");
        addSubLabel(linearLayoutNewCard2, "“译”按钮默认翻译");
        this.spOutgoingLang = new Spinner(this);
        this.spOutgoingLang.setAdapter((SpinnerAdapter) arrayAdapterDropdownAdapter);
        linearLayoutNewCard2.addView(borderedWrap(this.spOutgoingLang), new LinearLayout.LayoutParams(-1, -2));
        addHint(linearLayoutNewCard2, "输入框点“译”，把中文翻成这里选的语言；只影响“译”按钮。");
        this.cbInputKeepOriginal = addCheck(linearLayoutNewCard2, "保留原文发送");
        addHint(linearLayoutNewCard2, "勾选：点“译”后输入框里是中文一行 + 译文一行，发送时两行一起发；不勾只填译文。");
        LinearLayout linearLayoutNewCard3 = newCard(linearLayout);
        addTitle(linearLayoutNewCard3, "翻译引擎");
        addHint(linearLayoutNewCard3, "大模型模板：每个模板独立保存地址、密钥和模型；提示词所有模板共用");
        this.spProfile = new Spinner(this);
        linearLayoutNewCard3.addView(borderedWrap(this.spProfile), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout linearLayout2 = new LinearLayout(this);
        linearLayout2.setOrientation(0);
        this.btnSaveProfile = new Button(this);
        this.btnSaveProfile.setText("保存当前模板");
        styleSecondary(this.btnSaveProfile);
        this.btnSaveProfile.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.TranslateSettingsActivity.2
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                TranslateSettingsActivity.this.saveCurrentProfile();
            }
        });
        this.btnRenameProfile = new Button(this);
        this.btnRenameProfile.setText("改名");
        styleSecondary(this.btnRenameProfile);
        this.btnRenameProfile.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.TranslateSettingsActivity.3
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                TranslateSettingsActivity.this.showRenameProfileDialog();
            }
        });
        this.btnDeleteProfile = new Button(this);
        this.btnDeleteProfile.setText("删除当前模板");
        styleSecondary(this.btnDeleteProfile);
        this.btnDeleteProfile.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.TranslateSettingsActivity.4
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                TranslateSettingsActivity.this.deleteCurrentProfile();
            }
        });
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams.rightMargin = dp(8);
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(0, -2, 1.0f);
        layoutParams2.rightMargin = dp(8);
        linearLayout2.addView(this.btnSaveProfile, layoutParams);
        linearLayout2.addView(this.btnDeleteProfile, layoutParams2);
        linearLayout2.addView(this.btnRenameProfile, new LinearLayout.LayoutParams(0, -2, 1.0f));
        linearLayoutNewCard3.addView(linearLayout2, topMarginLp(10));
        this.etBaseUrl = addField(linearLayoutNewCard3, "API 地址", "例如 https://api.openai.com/v1");
        this.etApiKey = addField(linearLayoutNewCard3, "API 密钥", "sk-…（免密钥的公开 API 可空着）");
        this.etApiKey.setInputType(129);
        this.etModel = addField(linearLayoutNewCard3, "模型", "例如 gpt-4o-mini");
        addHint(linearLayoutNewCard3, "自定义大模型 API（OpenAI 兼容接口）。免费引擎不需要填这些，直接就能用。");
        LinearLayout linearLayoutNewCard4 = newCard(linearLayout);
        addTitle(linearLayoutNewCard4, "翻译提示词");
        this.etCustomPrompt = new EditText(this);
        this.etCustomPrompt.setMinLines(4);
        this.etCustomPrompt.setGravity(48);
        this.etCustomPrompt.setHint("可选。地名对照写在一起，如：老街-Lào Cai，河内-Hà Nội；也可写要求，如：地名按越南官方译名，不要直译");
        styleField(this.etCustomPrompt);
        linearLayoutNewCard4.addView(this.etCustomPrompt, new LinearLayout.LayoutParams(-1, -2));
        addHint(linearLayoutNewCard4, "所有大模型模板共用一个提示词；免费引擎（Google/Bing/MyMemory）不用提示词。");
        LinearLayout linearLayoutNewCard5 = newCard(linearLayout);
        addTitle(linearLayoutNewCard5, "调试");
        this.tvStatus = new TextView(this);
        this.tvStatus.setTextSize(2, 14.0f);
        this.tvStatus.setTextColor(cText2());
        linearLayoutNewCard5.addView(statusBox(this.tvStatus), new LinearLayout.LayoutParams(-1, -2));
        this.btnTestApi = new Button(this);
        this.btnTestApi.setText("测试当前 API");
        stylePrimary(this.btnTestApi);
        this.btnTestApi.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.TranslateSettingsActivity.5
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                try {
                    TranslateSettingsActivity.this.testApi();
                } catch (Throwable th) {
                    Log.e("ZALO-ZH", "test button click fail", th);
                    try {
                        TranslateSettingsActivity.this.btnTestApi.setEnabled(true);
                        TranslateSettingsActivity.this.btnTestApi.setText("测试当前 API");
                        Toast.makeText(TranslateSettingsActivity.this, "测试失败：" + th, 1).show();
                    } catch (Throwable th2) {
                    }
                }
            }
        });
        linearLayoutNewCard5.addView(this.btnTestApi, topMarginLp(10));
        addHint(linearLayoutNewCard5, "测试当前配置是否正常，能不能用。");
        buildArchiveSection(linearLayoutNewCard5);
        load();
        attachAutoSave();
    }

    private void buildArchiveSection(LinearLayout linearLayout) {
        addTitle(linearLayout, "消息存档");
        TextView textView = new TextView(this);
        textView.setTextSize(2, 14.0f);
        textView.setTextColor(cText2());
        textView.setText("统计中…");
        linearLayout.addView(statusBox(textView), topMarginLp(10));
        Button button = new Button(this);
        button.setText("查看存档");
        stylePrimary(button);
        button.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.TranslateSettingsActivity.6
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                TranslateSettingsActivity.this.showArchiveDialog();
            }
        });
        linearLayout.addView(button, topMarginLp(10));
        addHint(linearLayout, "对方撤回后，原文仍保留在这里。存档在模块自己的数据里，清 Zalo 数据不影响。");
        refreshArchiveCount(textView);
    }

    private void refreshArchiveCount(final TextView textView) {
        try {
            new Thread(new Runnable() { // from class: com.zalocn.TranslateSettingsActivity.7
                @Override // java.lang.Runnable
                public void run() {
                    final int iCount = MessageArchive.count(TranslateSettingsActivity.this);
                    TranslateSettingsActivity.this.runOnUiThread(new Runnable() { // from class: com.zalocn.TranslateSettingsActivity.7.1
                        @Override // java.lang.Runnable
                        public void run() {
                            try {
                                textView.setText(iCount >= 0 ? "已存档 " + iCount + " 条消息" : "存档读取失败");
                            } catch (Throwable th) {
                            }
                        }
                    });
                }
            }, "zalocn-archive-count").start();
        } catch (Throwable th) {
            textView.setText("存档读取失败");
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void showArchiveDialog() {
        try {
            new Thread(new Runnable() { // from class: com.zalocn.TranslateSettingsActivity.8
                @Override // java.lang.Runnable
                public void run() {
                    final String[] recent = MessageArchive.readRecent(TranslateSettingsActivity.this, 100);
                    TranslateSettingsActivity.this.runOnUiThread(new Runnable() { // from class: com.zalocn.TranslateSettingsActivity.8.1
                        @Override // java.lang.Runnable
                        public void run() {
                            try {
                                if (recent != null && recent.length != 0) {
                                    StringBuilder sb = new StringBuilder();
                                    for (int i = 0; i < recent.length; i++) {
                                        if (i > 0) {
                                            sb.append("\n\n");
                                        }
                                        sb.append(recent[i]);
                                    }
                                    ThemedDialog.confirm(TranslateSettingsActivity.this, "最近 " + recent.length + " 条存档", sb.toString(), "关闭", null, "", null);
                                    return;
                                }
                                ThemedDialog.confirm(TranslateSettingsActivity.this, "消息存档", "还没有存档记录。\n\n让消息在 Zalo 会话里显示一次即可存下；或在「设置 → 通知访问」开启本模块，没打开会话时也能存。", "知道了", null, "", null);
                            } catch (Throwable th) {
                                Log.e("ZALO-ZH", "show archive fail", th);
                            }
                        }
                    });
                }
            }, "zalocn-archive-read").start();
        } catch (Throwable th) {
            Log.e("ZALO-ZH", "show archive fail", th);
        }
    }

    private boolean activeProfileIsFree() {
        return (this.profiles == null || this.activeProfileIdx < 0 || this.activeProfileIdx >= this.profiles.size() || this.profiles.get(this.activeProfileIdx).engine == null || "ai".equals(this.profiles.get(this.activeProfileIdx).engine)) ? false : true;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void refreshEngineFields() {
        boolean zActiveProfileIsFree = activeProfileIsFree();
        boolean isIflytek = this.profiles != null && this.activeProfileIdx >= 0
                && this.activeProfileIdx < this.profiles.size()
                && "iflytek".equals(this.profiles.get(this.activeProfileIdx).engine);
        this.etBaseUrl.setEnabled(!zActiveProfileIsFree || isIflytek);
        this.etApiKey.setEnabled(!zActiveProfileIsFree);
        this.etModel.setEnabled(!zActiveProfileIsFree);
        this.etCustomPrompt.setEnabled(!zActiveProfileIsFree);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void fillApiFields(ModelProfile modelProfile) {
        this.etBaseUrl.setText(modelProfile.baseUrl);
        this.etApiKey.setText(modelProfile.apiKey);
        this.etModel.setText(modelProfile.model);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void switchProfile(int i) {
        try {
            switchProfileInner(i);
        } catch (Throwable th) {
            Log.e("ZALO-ZH", "switchProfile fail", th);
        }
    }

    private void switchProfileInner(int i) {
        if (this.profiles == null || i < 0 || i >= this.profiles.size() || i == this.activeProfileIdx) {
            return;
        }
        this.autoSaveHandler.removeCallbacks(this.autoSaveRunnable);
        saveQuietly();
        this.activeProfileIdx = i;
        ModelProfile.saveActiveName(this, this.profiles.get(i).name);
        fillApiFields(this.profiles.get(i));
        refreshEngineFields();
        refreshProfileButtons();
        saveQuietly();
        ModelProfile picked = this.profiles.get(i);
        com.translationandroid.provider.IflytekProviderClient.ensureHostIfSelected(this, picked.engine, picked.baseUrl);
        Toast.makeText(this, "已切换到“" + picked.name + "”", 0).show();
    }

    private ArrayAdapter<String> dropdownAdapter(String[] strArr) {
        return new ThemedSpinnerAdapter(this, strArr);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void refreshProfileSpinner() {
        this.updatingProfileSpinner = true;
        String[] strArr = new String[this.profiles.size() + 1];
        for (int i = 0; i < this.profiles.size(); i++) {
            strArr[i] = this.profiles.get(i).name;
        }
        strArr[this.profiles.size()] = NEW_PROFILE_ITEM;
        this.spProfile.setAdapter((SpinnerAdapter) dropdownAdapter(strArr));
        this.spProfile.setSelection(this.activeProfileIdx);
        this.updatingProfileSpinner = false;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void refreshProfileButtons() {
        boolean z = this.profiles != null && this.activeProfileIdx >= 0 && this.activeProfileIdx < this.profiles.size() && !this.profiles.get(this.activeProfileIdx).builtin;
        this.btnRenameProfile.setVisibility(0);
        this.btnDeleteProfile.setVisibility(0);
        this.btnRenameProfile.setEnabled(z);
        this.btnDeleteProfile.setEnabled(z);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void showNewProfileDialog() {
        try {
            LinearLayout linearLayout = new LinearLayout(this);
            linearLayout.setOrientation(1);
            final EditText editTextAddField = addField(linearLayout, "名称", "例如 我的DeepSeek");
            final EditText editTextAddField2 = addField(linearLayout, "API 地址", "例如 https://api.deepseek.com/v1");
            final EditText editTextAddField3 = addField(linearLayout, "API 密钥", "sk-…");
            final EditText editTextAddField4 = addField(linearLayout, "模型", "例如 deepseek-chat");
            editTextAddField3.setInputType(129);
            final Dialog dialog = new Dialog(this);
            dialog.requestWindowFeature(1);
            LinearLayout linearLayout2 = new LinearLayout(this);
            linearLayout2.setOrientation(1);
            linearLayout2.setPadding(dp(20), dp(16), dp(20), dp(12));
            TextView textView = new TextView(this);
            textView.setText("新建 AI 配置");
            textView.setTextSize(19.0f);
            textView.setTypeface(Typeface.DEFAULT_BOLD);
            textView.setTextColor(cText());
            linearLayout2.addView(textView);
            ScrollView scrollView = new ScrollView(this);
            scrollView.addView(linearLayout, new FrameLayout.LayoutParams(-1, -2));
            linearLayout2.addView(scrollView, new LinearLayout.LayoutParams(-1, -2, 1.0f));
            LinearLayout linearLayout3 = new LinearLayout(this);
            linearLayout3.setOrientation(0);
            linearLayout3.setGravity(8388629);
            TextView textView2 = new TextView(this);
            textView2.setText("取消");
            textView2.setTextSize(15.0f);
            textView2.setTextColor(cText2());
            textView2.setPadding(dp(20), dp(10), dp(20), dp(10));
            GradientDrawable gradientDrawable = new GradientDrawable();
            gradientDrawable.setShape(0);
            gradientDrawable.setCornerRadius(dp(22));
            gradientDrawable.setColor(0);
            gradientDrawable.setStroke(dp(1), cBorder2());
            textView2.setBackground(gradientDrawable);
            TextView textView3 = new TextView(this);
            textView3.setText("创建");
            textView3.setTextSize(15.0f);
            textView3.setTypeface(Typeface.DEFAULT_BOLD);
            textView3.setTextColor(-1);
            textView3.setPadding(dp(24), dp(10), dp(24), dp(10));
            GradientDrawable gradientDrawable2 = new GradientDrawable();
            gradientDrawable2.setShape(0);
            gradientDrawable2.setCornerRadius(dp(22));
            gradientDrawable2.setColor(cAccent());
            textView3.setBackground(gradientDrawable2);
            LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-2, -2);
            layoutParams.leftMargin = dp(8);
            linearLayout3.addView(textView2, layoutParams);
            linearLayout3.addView(textView3, layoutParams);
            LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(-1, -2);
            layoutParams2.topMargin = dp(12);
            linearLayout2.addView(linearLayout3, layoutParams2);
            GradientDrawable gradientDrawable3 = new GradientDrawable();
            gradientDrawable3.setShape(0);
            gradientDrawable3.setColor(cCard());
            gradientDrawable3.setCornerRadius(dp(18));
            linearLayout2.setBackground(gradientDrawable3);
            dialog.setContentView(linearLayout2);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(0));
                window.setLayout(dp(320), -2);
            }
            dialog.show();
            if (window != null) {
                window.setLayout(dp(320), -2);
            }
            textView2.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.TranslateSettingsActivity.9
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    dialog.dismiss();
                }
            });
            textView3.setOnClickListener(new View.OnClickListener() { // from class: com.zalocn.TranslateSettingsActivity.10
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    String strTrim = editTextAddField.getText().toString().trim();
                    String strTrim2 = editTextAddField2.getText().toString().trim();
                    String strTrim3 = editTextAddField3.getText().toString().trim();
                    String strTrim4 = editTextAddField4.getText().toString().trim();
                    if (strTrim.length() == 0) {
                        Toast.makeText(TranslateSettingsActivity.this, "先填个名称", 0).show();
                        return;
                    }
                    if (strTrim2.length() != 0 && strTrim4.length() != 0) {
                        if (ModelProfile.indexOfName(TranslateSettingsActivity.this.profiles, strTrim) >= 0) {
                            Toast.makeText(TranslateSettingsActivity.this, "这个名字已经有了", 0).show();
                            return;
                        }
                        ModelProfile modelProfile = new ModelProfile(strTrim, strTrim2, strTrim3, strTrim4, "ai", false);
                        TranslateSettingsActivity.this.profiles.add(modelProfile);
                        TranslateSettingsActivity.this.activeProfileIdx = TranslateSettingsActivity.this.profiles.size() - 1;
                        ModelProfile.save(TranslateSettingsActivity.this, TranslateSettingsActivity.this.profiles);
                        ModelProfile.saveActiveName(TranslateSettingsActivity.this, strTrim);
                        TranslateSettingsActivity.this.fillApiFields(modelProfile);
                        TranslateSettingsActivity.this.refreshProfileSpinner();
                        TranslateSettingsActivity.this.refreshProfileButtons();
                        TranslateSettingsActivity.this.refreshEngineFields();
                        TranslateSettingsActivity.this.saveQuietly();
                        dialog.dismiss();
                        Toast.makeText(TranslateSettingsActivity.this, "已创建“" + strTrim + "”", 0).show();
                        return;
                    }
                    Toast.makeText(TranslateSettingsActivity.this, "API 地址和模型要填", 0).show();
                }
            });
        } catch (Throwable th) {
            Log.e("ZALO-ZH", "showNewProfileDialog fail", th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void saveCurrentProfile() {
        try {
            saveQuietly();
            String str = (this.profiles == null || this.activeProfileIdx < 0 || this.activeProfileIdx >= this.profiles.size()) ? "" : this.profiles.get(this.activeProfileIdx).name;
            Toast.makeText(this, "已保存当前模板" + (str.length() > 0 ? "“" + str + "”" : ""), 0).show();
        } catch (Throwable th) {
            Log.e("ZALO-ZH", "saveCurrentProfile fail", th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void showRenameProfileDialog() {
        if (this.profiles == null || this.profiles.isEmpty()) {
            return;
        }
        ModelProfile modelProfile = this.profiles.get(this.activeProfileIdx);
        if (modelProfile.builtin) {
            Toast.makeText(this, "系统预设不能改名", 0).show();
        } else {
            ThemedDialog.prompt(this, palette(), "改模板名字", modelProfile.name, "模板名称", "保存", new ThemedDialog.TextCallback() { // from class: com.zalocn.TranslateSettingsActivity.11
                @Override // com.zalocn.ThemedDialog.TextCallback
                public void onText(String str) {
                    TranslateSettingsActivity.this.renameCurrentProfile(str);
                }
            });
        }
    }

    private ThemedDialog.Palette palette() {
        return new ThemedDialog.Palette() { // from class: com.zalocn.TranslateSettingsActivity.12
            @Override // com.zalocn.ThemedDialog.Palette
            public int card() {
                return TranslateSettingsActivity.this.cCard();
            }

            @Override // com.zalocn.ThemedDialog.Palette
            public int text() {
                return TranslateSettingsActivity.this.cText();
            }

            @Override // com.zalocn.ThemedDialog.Palette
            public int text2() {
                return TranslateSettingsActivity.this.cText2();
            }

            @Override // com.zalocn.ThemedDialog.Palette
            public int border2() {
                return TranslateSettingsActivity.this.cBorder2();
            }

            @Override // com.zalocn.ThemedDialog.Palette
            public int accent() {
                return TranslateSettingsActivity.this.cAccent();
            }
        };
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void renameCurrentProfile(String str) {
        if (str.length() == 0) {
            Toast.makeText(this, "先填个名字", 0).show();
            return;
        }
        ModelProfile modelProfile = this.profiles.get(this.activeProfileIdx);
        if (!str.equals(modelProfile.name) && ModelProfile.indexOfName(this.profiles, str) >= 0) {
            Toast.makeText(this, "这个名字已经有了", 0).show();
            return;
        }
        modelProfile.name = str;
        ModelProfile.save(this, this.profiles);
        ModelProfile.saveActiveName(this, str);
        refreshProfileSpinner();
        refreshProfileButtons();
        Toast.makeText(this, "已改名“" + str + "”", 0).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void deleteCurrentProfile() {
        if (this.profiles == null || this.profiles.isEmpty()) {
            return;
        }
        if (this.profiles.get(this.activeProfileIdx).builtin) {
            Toast.makeText(this, "系统预设不能删", 0).show();
            return;
        }
        this.profiles.remove(this.activeProfileIdx);
        ModelProfile.save(this, this.profiles);
        this.activeProfileIdx = 0;
        ModelProfile.saveActiveName(this, this.profiles.get(0).name);
        fillApiFields(this.profiles.get(0));
        refreshProfileSpinner();
        refreshProfileButtons();
        refreshEngineFields();
        saveQuietly();
        Toast.makeText(this, "已删除，切回“" + this.profiles.get(0).name + "”", 0).show();
    }

    private static int indexOfTargetLang(String str) {
        if (str != null) {
            for (int i = 0; i < TranslateConfig.TARGET_LANGS.length; i++) {
                if (TranslateConfig.TARGET_LANGS[i][0].equals(str)) {
                    return i;
                }
            }
        }
        return 0;
    }

    private void load() {
        TranslateConfig translateConfigLoadForSettings = TranslateConfig.loadForSettings(this);
        this.profiles = ModelProfile.load(this);
        if (this.profiles.isEmpty()) {
            this.profiles = ModelProfile.defaults();
            int iIndexOfValue = ModelProfile.indexOfValue(this.profiles, translateConfigLoadForSettings.baseUrl, translateConfigLoadForSettings.model);
            if (iIndexOfValue >= 0 && "ai".equals(this.profiles.get(iIndexOfValue).engine)) {
                this.activeProfileIdx = iIndexOfValue;
                this.profiles.get(iIndexOfValue).apiKey = translateConfigLoadForSettings.apiKey;
            } else {
                this.profiles.add(new ModelProfile("我的配置", translateConfigLoadForSettings.baseUrl, translateConfigLoadForSettings.apiKey, translateConfigLoadForSettings.model, "ai", false));
                this.activeProfileIdx = this.profiles.size() - 1;
            }
            ModelProfile.save(this, this.profiles);
            ModelProfile.saveActiveName(this, this.profiles.get(this.activeProfileIdx).name);
        } else {
            this.activeProfileIdx = ModelProfile.indexOfName(this.profiles, ModelProfile.loadActiveName(this));
            if (this.activeProfileIdx < 0) {
                this.activeProfileIdx = 0;
            }
        }
        fillApiFields(this.profiles.get(this.activeProfileIdx));
        this.etCustomPrompt.setText(translateConfigLoadForSettings.customPrompt);
        this.cbEnabled.setChecked(translateConfigLoadForSettings.enabled);
        this.cbUiLocalize.setChecked(translateConfigLoadForSettings.uiLocalize);
        this.spTargetLang.setSelection(indexOfTargetLang(translateConfigLoadForSettings.incomingTargetLang));
        this.spOutgoingLang.setSelection(indexOfTargetLang(translateConfigLoadForSettings.outgoingTargetLang));
        this.cbInputKeepOriginal.setChecked(translateConfigLoadForSettings.inputKeepOriginal);
        this.cbArchive.setChecked(MessageArchive.isEnabled(this));
        this.lastCfg = translateConfigLoadForSettings;
        refreshProfileSpinner();
        refreshProfileButtons();
        refreshEngineFields();
        refreshStatus(translateConfigLoadForSettings);
        saveQuietly();
    }

    private void attachAutoSave() {
        CompoundButton.OnCheckedChangeListener onCheckedChangeListener = new CompoundButton.OnCheckedChangeListener() { // from class: com.zalocn.TranslateSettingsActivity.13
            @Override // android.widget.CompoundButton.OnCheckedChangeListener
            public void onCheckedChanged(CompoundButton compoundButton, boolean z) {
                TranslateSettingsActivity.this.saveQuietly();
            }
        };
        this.cbEnabled.setOnCheckedChangeListener(onCheckedChangeListener);
        this.cbUiLocalize.setOnCheckedChangeListener(onCheckedChangeListener);
        this.cbInputKeepOriginal.setOnCheckedChangeListener(onCheckedChangeListener);
        this.cbArchive.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { // from class: com.zalocn.TranslateSettingsActivity.14
            @Override // android.widget.CompoundButton.OnCheckedChangeListener
            public void onCheckedChanged(CompoundButton compoundButton, boolean z) {
                MessageArchive.setEnabled(TranslateSettingsActivity.this, z);
            }
        });
        this.spTargetLang.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() { // from class: com.zalocn.TranslateSettingsActivity.15
            @Override // android.widget.AdapterView.OnItemSelectedListener
            public void onItemSelected(AdapterView<?> adapterView, View view, int i, long j) {
                TranslateSettingsActivity.this.saveQuietly();
            }

            @Override // android.widget.AdapterView.OnItemSelectedListener
            public void onNothingSelected(AdapterView<?> adapterView) {
            }
        });
        this.spOutgoingLang.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() { // from class: com.zalocn.TranslateSettingsActivity.16
            @Override // android.widget.AdapterView.OnItemSelectedListener
            public void onItemSelected(AdapterView<?> adapterView, View view, int i, long j) {
                TranslateSettingsActivity.this.saveQuietly();
            }

            @Override // android.widget.AdapterView.OnItemSelectedListener
            public void onNothingSelected(AdapterView<?> adapterView) {
            }
        });
        this.spProfile.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() { // from class: com.zalocn.TranslateSettingsActivity.17
            @Override // android.widget.AdapterView.OnItemSelectedListener
            public void onItemSelected(AdapterView<?> adapterView, View view, int i, long j) {
                if (!TranslateSettingsActivity.this.updatingProfileSpinner) {
                    if (i >= TranslateSettingsActivity.this.profiles.size()) {
                        TranslateSettingsActivity.this.spProfile.setSelection(TranslateSettingsActivity.this.activeProfileIdx);
                        TranslateSettingsActivity.this.showNewProfileDialog();
                    } else {
                        TranslateSettingsActivity.this.switchProfile(i);
                    }
                }
            }

            @Override // android.widget.AdapterView.OnItemSelectedListener
            public void onNothingSelected(AdapterView<?> adapterView) {
            }
        });
        View.OnFocusChangeListener onFocusChangeListener = new View.OnFocusChangeListener() { // from class: com.zalocn.TranslateSettingsActivity.18
            @Override // android.view.View.OnFocusChangeListener
            public void onFocusChange(View view, boolean z) {
                if (!z) {
                    TranslateSettingsActivity.this.saveQuietly();
                }
            }
        };
        this.etBaseUrl.setOnFocusChangeListener(onFocusChangeListener);
        this.etApiKey.setOnFocusChangeListener(onFocusChangeListener);
        this.etModel.setOnFocusChangeListener(onFocusChangeListener);
        this.etCustomPrompt.setOnFocusChangeListener(onFocusChangeListener);
        TextWatcher textWatcher = new TextWatcher() { // from class: com.zalocn.TranslateSettingsActivity.19
            @Override // android.text.TextWatcher
            public void beforeTextChanged(CharSequence charSequence, int i, int i2, int i3) {
            }

            @Override // android.text.TextWatcher
            public void onTextChanged(CharSequence charSequence, int i, int i2, int i3) {
            }

            @Override // android.text.TextWatcher
            public void afterTextChanged(Editable editable) {
                TranslateSettingsActivity.this.scheduleAutoSave();
            }
        };
        this.etBaseUrl.addTextChangedListener(textWatcher);
        this.etApiKey.addTextChangedListener(textWatcher);
        this.etModel.addTextChangedListener(textWatcher);
        this.etCustomPrompt.addTextChangedListener(textWatcher);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void scheduleAutoSave() {
        this.autoSaveHandler.removeCallbacks(this.autoSaveRunnable);
        this.autoSaveHandler.postDelayed(this.autoSaveRunnable, 500L);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void saveQuietly() {
        try {
            saveInternal();
        } catch (Throwable th) {
            Log.e("ZALO-ZH", "saveQuietly fail", th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void testApi() {
        try {
            final TranslateConfig translateConfig = new TranslateConfig();
            translateConfig.baseUrl = this.etBaseUrl.getText().toString().trim();
            translateConfig.apiKey = this.etApiKey.getText().toString().trim();
            translateConfig.model = this.etModel.getText().toString().trim();
            translateConfig.customPrompt = this.etCustomPrompt.getText().toString().trim();
            if (this.profiles != null && this.activeProfileIdx >= 0 && this.activeProfileIdx < this.profiles.size()) {
                translateConfig.engine = this.profiles.get(this.activeProfileIdx).engine;
            }
            if ("ai".equals(translateConfig.engine) && !translateConfig.hasApi()) {
                Toast.makeText(this, "请先填 API 地址和模型", 1).show();
                return;
            }
            this.btnTestApi.setEnabled(false);
            this.btnTestApi.setText("测试中…");
            Log.d("ZALO-ZH", "testApi thread start, engine=" + translateConfig.engine);
            new Thread(new Runnable() { // from class: com.zalocn.TranslateSettingsActivity.20
                @Override // java.lang.Runnable
                public void run() {
                    NetBind.bind(TranslateSettingsActivity.this);
                    String tmpResult = null;
                    String tmpRoute = "";
                    String tmpError = null;
                    try {
                        com.translationcore.model.TranslationResult res = TransRouter.translatePrimaryOnlyResult(translateConfig, "你好，请问这个多少钱？", "zh", "vi", null);
                        tmpResult = res.text;
                        tmpRoute = res.text == null || res.routeId == null ? "fail" : res.routeId.labelForEngine(translateConfig.engine);
                        tmpError = res.error == null ? null : com.translationcore.model.ErrorKind.userMessage(res.error);
                    } catch (Throwable th) {
                        Log.e("ZALO-ZH", "testApi translate fail", th);
                        tmpError = th.getMessage() != null ? th.getMessage() : String.valueOf(th);
                    }
                    final String strTranslatePrimaryOnly = tmpResult;
                    final String capturedRoute = tmpRoute;
                    final String capturedError = tmpError;
                    TranslateSettingsActivity.this.runOnUiThread(new Runnable() { // from class: com.zalocn.TranslateSettingsActivity.20.1
                        @Override // java.lang.Runnable
                        public void run() {
                            try {
                                Log.d("ZALO-ZH", "testApi result out=" + (strTranslatePrimaryOnly != null ? "ok" : "null") + " lastError=" + capturedError + " primaryRoute=" + capturedRoute);
                                TranslateSettingsActivity.this.btnTestApi.setEnabled(true);
                                TranslateSettingsActivity.this.btnTestApi.setText("测试当前 API");
                                if (strTranslatePrimaryOnly != null) {
                                    TranslateSettingsActivity.this.tvStatus.setText("当前模板可用（引擎 " + capturedRoute + "）：" + strTranslatePrimaryOnly);
                                    Toast.makeText(TranslateSettingsActivity.this, "当前模板配置能正常使用", 1).show();
                                } else {
                                    String str = capturedError;
                                    if (str == null) {
                                        str = "请检查 API 地址、密钥、模型与网络";
                                    }
                                    TranslateSettingsActivity.this.tvStatus.setText("当前模板不可用：" + str);
                                    Toast.makeText(TranslateSettingsActivity.this, "当前模板不可用：" + str, 1).show();
                                }
                            } catch (Throwable th2) {
                                try {
                                    TranslateSettingsActivity.this.btnTestApi.setEnabled(true);
                                    TranslateSettingsActivity.this.btnTestApi.setText("测试当前 API");
                                } catch (Throwable th3) {
                                }
                            }
                        }
                    });
                }
            }).start();
        } catch (Throwable th) {
            try {
                this.btnTestApi.setEnabled(true);
                this.btnTestApi.setText("测试当前 API");
            } catch (Throwable th2) {
            }
            try {
                Toast.makeText(this, "测试失败：" + th, 1).show();
            } catch (Throwable th3) {
            }
            Log.e("ZALO-ZH", "testApi fail", th);
        }
    }

    private void saveInternal() {
        TranslateConfig translateConfig = new TranslateConfig();
        translateConfig.baseUrl = this.etBaseUrl.getText().toString().trim();
        translateConfig.apiKey = this.etApiKey.getText().toString().trim();
        translateConfig.model = this.etModel.getText().toString().trim();
        if (translateConfig.model.length() == 0) {
            translateConfig.model = TranslateConfig.DEFAULT_MODEL;
        }
        translateConfig.enabled = this.cbEnabled.isChecked();
        translateConfig.uiLocalize = this.cbUiLocalize.isChecked();
        int selectedItemPosition = this.spTargetLang.getSelectedItemPosition();
        if (selectedItemPosition >= 0 && selectedItemPosition < TranslateConfig.TARGET_LANGS.length) {
            translateConfig.incomingTargetLang = TranslateConfig.TARGET_LANGS[selectedItemPosition][0];
        }
        int selectedItemPosition2 = this.spOutgoingLang.getSelectedItemPosition();
        if (selectedItemPosition2 >= 0 && selectedItemPosition2 < TranslateConfig.TARGET_LANGS.length) {
            translateConfig.outgoingTargetLang = TranslateConfig.TARGET_LANGS[selectedItemPosition2][0];
        }
        translateConfig.customPrompt = this.etCustomPrompt.getText().toString().trim();
        translateConfig.inputKeepOriginal = this.cbInputKeepOriginal.isChecked();
        if (this.profiles != null && this.activeProfileIdx >= 0 && this.activeProfileIdx < this.profiles.size()) {
            ModelProfile modelProfile = this.profiles.get(this.activeProfileIdx);
            translateConfig.engine = modelProfile.engine;
            modelProfile.baseUrl = translateConfig.baseUrl;
            modelProfile.apiKey = translateConfig.apiKey;
            modelProfile.model = translateConfig.model;
            ModelProfile.save(this, this.profiles);
        }
        translateConfig.saveForSettings(this);
        TransRouter.clearCache();
        this.lastCfg = translateConfig;
        refreshStatus(translateConfig);
    }

    private void refreshStatus(TranslateConfig translateConfig) {
        try {
            refreshStatusInner(translateConfig);
        } catch (Throwable th) {
            Log.e("ZALO-ZH", "refreshStatus fail", th);
        }
    }

    private void refreshStatusInner(TranslateConfig translateConfig) {
        StringBuilder sb = new StringBuilder();
        String str = (this.profiles == null || this.activeProfileIdx < 0 || this.activeProfileIdx >= this.profiles.size()) ? null : this.profiles.get(this.activeProfileIdx).name;
        if (translateConfig.engine != null && !"ai".equals(translateConfig.engine)) {
            StringBuilder sbAppend = sb.append("状态：当前引擎 ");
            if (str == null) {
                str = translateConfig.engine;
            }
            sbAppend.append(str).append("iflytek".equals(translateConfig.engine)
                            ? "（本地桥接 " + translateConfig.baseUrl + "，需安装并打开讯飞翻译）"
                            : "（免费，不用配置）").append(translateConfig.enabled ? "收到的自动翻成" + TranslateConfig.targetLangName(translateConfig.incomingTargetLang) + "；" : "收到的不自动翻；").append("输入框点“译”，翻译为默认语言。");
        } else if (!translateConfig.hasApi()) {
            sb.append("状态：未填 API 地址或密钥，翻译功能暂不可用。");
        } else {
            sb.append("状态：已配置 ").append(translateConfig.model).append("，").append(translateConfig.enabled ? "收到的自动翻成" + TranslateConfig.targetLangName(translateConfig.incomingTargetLang) + "；" : "收到的不自动翻；").append("输入框点“译”，翻译为默认语言。");
        }
        if ("ai".equals(translateConfig.engine) && translateConfig.baseUrl != null && translateConfig.baseUrl.length() > 0 && !translateConfig.baseUrl.startsWith("https://")) {
            sb.append("\n⚠ API 地址不是 https，密钥将明文传输，建议改成 https 地址。");
        }
        sb.append("\nZalo系统汉化").append(translateConfig.uiLocalize ? "开。" : "关。");
        boolean isIflytek = "iflytek".equals(translateConfig.engine);
        final int seq = ++this.bridgeStatusSeq;
        if (isIflytek) {
            sb.append("\n桥接状态：检测中…");
        }
        final String baseText = sb.toString();
        this.tvStatus.setText(baseText);
        if (isIflytek) {
            final String endpoint = translateConfig.baseUrl;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    final String st = com.translationandroid.provider.IflytekProviderClient.queryStatus(endpoint);
                    TranslateSettingsActivity.this.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (seq != TranslateSettingsActivity.this.bridgeStatusSeq || TranslateSettingsActivity.this.isFinishing()) {
                                return;
                            }
                            String line = st != null ? ("桥接状态：" + st) : "桥接状态：未连接（请打开讯飞翻译）";
                            TranslateSettingsActivity.this.tvStatus.setText(baseText.replace("桥接状态：检测中…", line));
                        }
                    });
                }
            }, "zalo-bridge-status");
            t.setDaemon(true);
            t.start();
        }
    }

    private int dp(int i) {
        return (int) TypedValue.applyDimension(1, i, getResources().getDisplayMetrics());
    }

    private LinearLayout newCard(LinearLayout linearLayout) {
        LinearLayout linearLayout2 = new LinearLayout(this);
        linearLayout2.setOrientation(1);
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setColor(cCard());
        gradientDrawable.setStroke(dp(1), cBorder());
        gradientDrawable.setCornerRadius(dp(12));
        linearLayout2.setBackground(gradientDrawable);
        linearLayout2.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.bottomMargin = dp(12);
        linearLayout.addView(linearLayout2, layoutParams);
        return linearLayout2;
    }

    private LinearLayout borderedWrap(View view) {
        LinearLayout linearLayout = new LinearLayout(this);
        linearLayout.setOrientation(1);
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setColor(cCard());
        gradientDrawable.setStroke(dp(1), cBorder2());
        gradientDrawable.setCornerRadius(dp(8));
        linearLayout.setBackground(gradientDrawable);
        linearLayout.setPadding(dp(4), dp(2), dp(4), dp(2));
        linearLayout.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return linearLayout;
    }

    private void styleField(EditText editText) {
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setColor(cCard());
        gradientDrawable.setStroke(dp(1), cBorder2());
        gradientDrawable.setCornerRadius(dp(8));
        editText.setBackground(gradientDrawable);
        editText.setPadding(dp(10), dp(8), dp(10), dp(8));
        editText.setTextSize(2, 16.0f);
        editText.setTextColor(cText());
        editText.setHintTextColor(cHint());
    }

    private void stylePrimary(Button button) {
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setColor(cAccent());
        gradientDrawable.setCornerRadius(dp(8));
        button.setBackground(gradientDrawable);
        button.setTextColor(cCard());
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(10), dp(8), dp(10), dp(8));
    }

    private void styleSecondary(Button button) {
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setColor(cCard());
        gradientDrawable.setStroke(dp(1), cBorder2());
        gradientDrawable.setCornerRadius(dp(8));
        button.setBackground(gradientDrawable);
        button.setTextColor(cText2());
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(8), dp(6), dp(8), dp(6));
    }

    private LinearLayout statusBox(View view) {
        LinearLayout linearLayout = new LinearLayout(this);
        linearLayout.setOrientation(1);
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setColor(cStatus());
        gradientDrawable.setStroke(dp(1), cBorder2());
        gradientDrawable.setCornerRadius(dp(8));
        linearLayout.setBackground(gradientDrawable);
        linearLayout.setPadding(dp(12), dp(10), dp(12), dp(10));
        linearLayout.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return linearLayout;
    }

    private LinearLayout.LayoutParams topMarginLp(int i) {
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.topMargin = dp(i);
        return layoutParams;
    }

    private void addTitle(LinearLayout linearLayout, String str) {
        TextView textView = new TextView(this);
        textView.setText(str);
        textView.setTextSize(2, 16.0f);
        textView.setTypeface(Typeface.DEFAULT_BOLD);
        textView.setTextColor(cAccent());
        textView.setPadding(0, dp(8), 0, dp(4));
        linearLayout.addView(textView);
    }

    private void addSubLabel(LinearLayout linearLayout, String str) {
        TextView textView = new TextView(this);
        textView.setText(str);
        textView.setTextSize(2, 14.0f);
        textView.setTypeface(Typeface.DEFAULT_BOLD);
        textView.setTextColor(cText2());
        textView.setPadding(0, dp(8), 0, dp(2));
        linearLayout.addView(textView);
    }

    private void addBigTitle(LinearLayout linearLayout, String str) {
        TextView textView = new TextView(this);
        textView.setText(str);
        textView.setTextSize(2, 20.0f);
        textView.setTypeface(Typeface.DEFAULT_BOLD);
        textView.setTextColor(cAccent());
        textView.setPadding(0, dp(8), 0, dp(4));
        linearLayout.addView(textView);
    }

    private void addHint(LinearLayout linearLayout, String str) {
        TextView textView = new TextView(this);
        textView.setText(str);
        textView.setTextSize(2, 13.0f);
        textView.setTextColor(cHint());
        textView.setPadding(0, 0, 0, dp(8));
        linearLayout.addView(textView);
    }

    private EditText addField(LinearLayout linearLayout, String str, String str2) {
        TextView textView = new TextView(this);
        textView.setText(str);
        textView.setTextColor(cText2());
        textView.setPadding(0, dp(8), 0, dp(2));
        linearLayout.addView(textView);
        EditText editText = new EditText(this);
        editText.setHint(str2);
        editText.setSingleLine(true);
        styleField(editText);
        linearLayout.addView(editText, new LinearLayout.LayoutParams(-1, -2));
        return editText;
    }

    private CheckBox addCheck(LinearLayout linearLayout, String str) {
        CheckBox checkBox = new CheckBox(this);
        checkBox.setText(str);
        checkBox.setTextColor(cText());
        linearLayout.addView(checkBox);
        return checkBox;
    }
}
