package com.zalocn;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.res.Configuration;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;


/**
 * 翻译功能设置界面（模块 APK 自带的启动器入口）。
 *
 * 纯代码写 UI，不依赖 XML 布局资源；图标走 res/mipmap（构建脚本用 aapt2 打包）。
 * 配置存在模块自身 prefs 里，LSPosed 重定向后仅 Zalo 进程可读，普通 App
 * 读不到；API 密钥只发往用户自己填的 API 地址。全部收到的消息与上下文
 * 都会发到你填的 API 地址——用中转服务的话，中转方能看到所有聊天内容。
 */
public class TranslateSettingsActivity extends Activity {

    /* ---------- 主题色：跟随系统暗色模式，所有写死颜色都从这里取 ---------- */
    private boolean dark = false;
    // 亮色
    private static final int L_BG       = 0xFFF5F5F5; // 页面背景
    private static final int L_CARD     = 0xFFFFFFFF; // 卡片/输入框/下拉外框底色
    private static final int L_BORDER   = 0xFFE0E0E0; // 卡片边框
    private static final int L_BORDER2  = 0xFFCCCCCC; // 输入框/按钮/状态框边框
    private static final int L_TEXT     = 0xFF222222; // 标题文字
    private static final int L_TEXT2    = 0xFF333333; // 次要文字/按钮字
    private static final int L_HINT     = 0xFF757575; // 说明文字
    private static final int L_STATUS   = 0xFFF5F5F5; // 状态框底色
    // 暗色
    private static final int D_BG       = 0xFF121212; // 页面背景
    private static final int D_CARD     = 0xFF1E1E1E; // 卡片/输入框/下拉外框底色
    private static final int D_BORDER   = 0xFF333333; // 卡片边框
    private static final int D_BORDER2  = 0xFF444444; // 输入框/按钮/状态框边框
    private static final int D_TEXT     = 0xFFECECEC; // 标题文字
    private static final int D_TEXT2    = 0xFFDADADA; // 次要文字/按钮字
    private static final int D_HINT     = 0xFF9E9E9E; // 说明文字
    private static final int D_STATUS   = 0xFF2A2A2A; // 状态框底色
    // 主题无关
    private static final int ACCENT     = 0xFF4C9AFF; // 蓝色强调（暗色下稍亮，亮色沿用 Zalo 蓝）

    // 统一色板：常量与判定都走 Colors 共享类（与 WXFY 同一套颜色）。
    // 这里只保留方法名做代理，避免改动所有调用点。
    private int cBg()      { return Colors.bg(this); }
    private int cCard()    { return Colors.card(this); }
    private int cBorder()  { return Colors.border(this); }
    private int cBorder2() { return Colors.border2(this); }
    private int cText()    { return Colors.text(this); }
    private int cText2()   { return Colors.text2(this); }
    private int cHint()    { return Colors.hint(this); }
    private int cStatus()  { return Colors.status(this); }
    private int cAccent()  { return Colors.accent(this); }
    private boolean isDarkMode() {
        try {
            int mask = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return mask == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable t) {
            return false;
        }
    }

    private EditText etBaseUrl;
    private EditText etApiKey;
    private EditText etModel;
    private CheckBox cbEnabled;
    private CheckBox cbUiLocalize;
    /** 「撤回信息抓取」总开关（控制消息存档，独立于翻译配置）。 */
    private CheckBox cbArchive;
    private Spinner spTargetLang;
    private Spinner spOutgoingLang;
    private Spinner spProfile;
    private Button btnSaveProfile;
    private Button btnRenameProfile;
    private Button btnDeleteProfile;
    private EditText etCustomPrompt;
    private CheckBox cbInputKeepOriginal;
    private TextView tvStatus;
    private Button btnTestApi;
    private TranslateConfig lastCfg;

    /** 大模型模板：下拉框显示的模板就是当前生效的大模型，各存各的 API 数据。 */
    private List<ModelProfile> profiles;
    private int activeProfileIdx;
    /** 刷新模板下拉框时屏蔽 onItemSelected，避免 setAdapter/setSelection 误触发切换。 */
    private boolean updatingProfileSpinner;
    /** 下拉框最后一项是「＋ 新建 AI 配置」；选中它时用这个常量识别。 */
    private static final String NEW_PROFILE_ITEM = "＋ 新建 AI 配置";

    /** 文字框“每次修改自动保存”：输入停 500ms 后静默保存一次。 */
    private final Handler autoSaveHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoSaveRunnable = new Runnable() {
        @Override
        public void run() {
            saveQuietly();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dark = isDarkMode();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(cBg());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        TextView tvPageTitle = new TextView(this);
        tvPageTitle.setText("Zalo中文增强模块 · 翻译设置");
        tvPageTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        tvPageTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvPageTitle.setTextColor(cText());
        tvPageTitle.setPadding(0, 0, 0, dp(4));
        root.addView(tvPageTitle);
        // 版面设计思路（一行说明，放在所有板块前面）。
        addHint(root, "看是收到的消息和 Zalo 系统汉化，说是发出去的消息；下面是引擎、提示词、调试。");
        addHint(root, "翻译走你自己填的大模型 API，密钥只发往你填的地址；收到的消息与上下文会发到该地址。");

        // 看：收到的消息翻成自己能看懂的语言；Zalo 系统汉化（功能界面）也属于看。
        LinearLayout cardSee = newCard(root);
        addBigTitle(cardSee, "看");
        addHint(cardSee, "将您看到的信息翻译为需要的语言。");
        addSubLabel(cardSee, "默认译文语言");
        spTargetLang = new Spinner(this);
        String[] targetNames = new String[TranslateConfig.TARGET_LANGS.length];
        for (int i = 0; i < targetNames.length; i++) {
            targetNames[i] = TranslateConfig.TARGET_LANGS[i][1];
        }
        ArrayAdapter<String> targetAdapter = dropdownAdapter(targetNames);
        spTargetLang.setAdapter(targetAdapter);
        cardSee.addView(borderedWrap(spTargetLang), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addHint(cardSee, "新消息立即按新语言翻；已显示的旧消息重进会话后重翻。");
        cbEnabled = addCheck(cardSee, "信息自动翻译");
        addHint(cardSee, "打开后，别人发来的消息会在原文下方多一行译文。");
        cbUiLocalize = addCheck(cardSee, "Zalo系统汉化");
        addHint(cardSee, "打开后，Zalo 的界面文字显示中文；关掉恢复越文原样。改完要强停 Zalo 再重开才生效；消息翻译不受影响。");
        cbArchive = addCheck(cardSee, "撤回信息抓取");
        addHint(cardSee, "打开后，收到的消息先存一份到模块自己的数据里。"
                + "对方撤回时 Zalo 会清掉原文，但这里仍能看到；"
                + "关掉则不再新增存档（已有存档保留）。"
                + "存档在「调试 → 消息存档」查看。");

        // 说：把自己要说的话翻成对方的语言。
        LinearLayout cardSay = newCard(root);
        addBigTitle(cardSay, "说");
        addHint(cardSay, "将您发送的内容翻译为其他语言（输入框触发）。");
        addSubLabel(cardSay, "“译”按钮默认翻译");
        spOutgoingLang = new Spinner(this);
        spOutgoingLang.setAdapter(targetAdapter);
        cardSay.addView(borderedWrap(spOutgoingLang), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addHint(cardSay, "输入框点“译”，把中文翻成这里选的语言；只影响“译”按钮。");
        cbInputKeepOriginal = addCheck(cardSay, "保留原文发送");
        addHint(cardSay, "勾选：点“译”后输入框里是中文一行 + 译文一行，发送时两行一起发；不勾只填译文。");

        LinearLayout cardEngine = newCard(root);
        addTitle(cardEngine, "翻译引擎");
        addHint(cardEngine, "大模型模板：每个模板独立保存地址、密钥和模型；提示词所有模板共用");
        spProfile = new Spinner(this);
        cardEngine.addView(borderedWrap(spProfile), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout rowProfileBtns = new LinearLayout(this);
        rowProfileBtns.setOrientation(LinearLayout.HORIZONTAL);
        btnSaveProfile = new Button(this);
        btnSaveProfile.setText("保存当前模板");
        styleSecondary(btnSaveProfile);
        btnSaveProfile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveCurrentProfile();
            }
        });
        btnRenameProfile = new Button(this);
        btnRenameProfile.setText("改名");
        styleSecondary(btnRenameProfile);
        btnRenameProfile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showRenameProfileDialog();
            }
        });
        btnDeleteProfile = new Button(this);
        btnDeleteProfile.setText("删除当前模板");
        styleSecondary(btnDeleteProfile);
        btnDeleteProfile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                deleteCurrentProfile();
            }
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half.rightMargin = dp(8);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.rightMargin = dp(8);
        rowProfileBtns.addView(btnSaveProfile, half);
        rowProfileBtns.addView(btnDeleteProfile, half2);
        rowProfileBtns.addView(btnRenameProfile, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cardEngine.addView(rowProfileBtns, topMarginLp(10));
        etBaseUrl = addField(cardEngine, "API 地址", "例如 https://api.openai.com/v1");
        etApiKey = addField(cardEngine, "API 密钥", "sk-…（免密钥的公开 API 可空着）");
        etApiKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etModel = addField(cardEngine, "模型", "例如 gpt-4o-mini");
        addHint(cardEngine, "自定义大模型 API（OpenAI 兼容接口）。免费引擎不需要填这些，直接就能用。");

        LinearLayout cardPrompt = newCard(root);
        addTitle(cardPrompt, "翻译提示词");
        etCustomPrompt = new EditText(this);
        etCustomPrompt.setMinLines(4);
        etCustomPrompt.setGravity(Gravity.TOP);
        etCustomPrompt.setHint("可选。地名对照写在一起，如：老街-Lào Cai，河内-Hà Nội；也可写要求，如：地名按越南官方译名，不要直译");
        styleField(etCustomPrompt);
        cardPrompt.addView(etCustomPrompt, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addHint(cardPrompt, "所有大模型模板共用一个提示词；免费引擎（Google/Bing/MyMemory）不用提示词。");

        LinearLayout cardDebug = newCard(root);
        addTitle(cardDebug, "调试");
        // 状态文字放进浅灰底的状态框里，和按钮、说明分开，一眼能看清。
        tvStatus = new TextView(this);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvStatus.setTextColor(cText2());
        cardDebug.addView(statusBox(tvStatus), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnTestApi = new Button(this);
        btnTestApi.setText("测试当前 API");
        stylePrimary(btnTestApi);
        btnTestApi.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    testApi();
                } catch (Throwable t) {
                    // 点下按钮本身就出问题：只弹提示、恢复按钮，绝不退出页面
                    Log.e("ZALO-ZH", "test button click fail", t);
                    try {
                        btnTestApi.setEnabled(true);
                        btnTestApi.setText("测试当前 API");
                        Toast.makeText(TranslateSettingsActivity.this,
                                "测试失败：" + t, Toast.LENGTH_LONG).show();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        cardDebug.addView(btnTestApi, topMarginLp(10));
        addHint(cardDebug, "测试当前配置是否正常，能不能用。");

        // [ZALOCN] 消息存档入口：撤回后原文仍可在这里看到
        buildArchiveSection(cardDebug);

        load();
        attachAutoSave();
    }

    // ============================================================
    // 消息存档查看（撤回后原文仍在这里）
    // ============================================================

    /**
     * 「调试」卡片里的消息存档入口。
     *
     * 存档本身由 MessageHook（渲染时）和 ArchiveNotificationListener（通知到达时）
     * 两个通道写入 /data/data/com.zalocn/databases/archive.db，
     * 这里只负责展示。
     */
    private void buildArchiveSection(LinearLayout cardDebug) {
        addTitle(cardDebug, "消息存档");

        final TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTextColor(cText2());
        tv.setText("统计中…");
        cardDebug.addView(statusBox(tv), topMarginLp(10));

        Button btnView = new Button(this);
        btnView.setText("查看存档");
        stylePrimary(btnView);
        btnView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showArchiveDialog();
            }
        });
        cardDebug.addView(btnView, topMarginLp(10));
        addHint(cardDebug,
                "对方撤回后，原文仍保留在这里。存档在模块自己的数据里，清 Zalo 数据不影响。");

        refreshArchiveCount(tv);
    }

    /** 后台统计存档条数（不能在主线程查库）。 */
    private void refreshArchiveCount(final TextView tv) {
        try {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final int n = MessageArchive.count(TranslateSettingsActivity.this);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                tv.setText(n >= 0 ? ("已存档 " + n + " 条消息") : "存档读取失败");
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            }, "zalocn-archive-count").start();
        } catch (Throwable t) {
            tv.setText("存档读取失败");
        }
    }

    /** 弹出最近存档列表（后台读库，不卡 UI）。 */
    private void showArchiveDialog() {
        try {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final String[] lines =
                            MessageArchive.readRecent(TranslateSettingsActivity.this, 100);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (lines == null || lines.length == 0) {
                                    ThemedDialog.confirm(TranslateSettingsActivity.this,
                                            "消息存档",
                                            "还没有存档记录。\n\n"
                                                    + "让消息在 Zalo 会话里显示一次即可存下；"
                                                    + "或在「设置 → 通知访问」开启本模块，"
                                                    + "没打开会话时也能存。",
                                            "知道了", null, "", null);
                                    return;
                                }
                                StringBuilder sb = new StringBuilder();
                                for (int i = 0; i < lines.length; i++) {
                                    if (i > 0) {
                                        sb.append("\n\n");
                                    }
                                    sb.append(lines[i]);
                                }
                                ThemedDialog.confirm(TranslateSettingsActivity.this,
                                        "最近 " + lines.length + " 条存档",
                                        sb.toString(),
                                        "关闭", null, "", null);
                            } catch (Throwable t) {
                                Log.e("ZALO-ZH", "show archive fail", t);
                            }
                        }
                    });
                }
            }, "zalocn-archive-read").start();
        } catch (Throwable t) {
            Log.e("ZALO-ZH", "show archive fail", t);
        }
    }

    /** 当前模板是否是免费网页翻译引擎（不用填 API 地址/密钥/模型）。 */
    private boolean activeProfileIsFree() {
        return profiles != null && activeProfileIdx >= 0 && activeProfileIdx < profiles.size()
                && profiles.get(activeProfileIdx).engine != null
                && !"ai".equals(profiles.get(activeProfileIdx).engine);
    }

    /** 免费引擎时禁用 API 输入框（不需要填），大模型模板时启用。提示词全局共用，始终可填。 */
    private void refreshEngineFields() {
        boolean free = activeProfileIsFree();
        etBaseUrl.setEnabled(!free);
        etApiKey.setEnabled(!free);
        etModel.setEnabled(!free);
        // [WXFY同步] 4个UI一致性：补上 etCustomPrompt 的 enable/disable
        etCustomPrompt.setEnabled(!free);
    }

    /** 把一个模板的 API 数据填进输入框（提示词不跟模板走，切换时不动）。 */
    private void fillApiFields(ModelProfile p) {
        etBaseUrl.setText(p.baseUrl);
        etApiKey.setText(p.apiKey);
        etModel.setText(p.model);
    }

    /** 切换模板：先把当前界面上的值存回旧模板，再换新模板并立即生效。 */
    private void switchProfile(int pos) {
        try {
            switchProfileInner(pos);
        } catch (Throwable t) {
            Log.e("ZALO-ZH", "switchProfile fail", t);
        }
    }

    private void switchProfileInner(int pos) {
        if (profiles == null || pos < 0 || pos >= profiles.size() || pos == activeProfileIdx) {
            return;
        }
        autoSaveHandler.removeCallbacks(autoSaveRunnable); // 挂起的防抖保存作废，避免切模板后多写一次
        saveQuietly(); // 当前值先存回旧模板
        activeProfileIdx = pos;
        ModelProfile.saveActiveName(this, profiles.get(pos).name);
        fillApiFields(profiles.get(pos));
        refreshEngineFields();
        refreshProfileButtons();
        saveQuietly(); // 新模板的值写进扁平配置，Zalo 侧立即按新引擎翻
        Toast.makeText(this, "已切换到“" + profiles.get(pos).name + "”",
                Toast.LENGTH_SHORT).show();
    }

    /** 下拉菜单适配器：三个下拉菜单共用。弹出的选项加宽（左右 16dp、上下 12dp 内边距，
     * 16sp 字）+ 淡灰底色（#F5F5F5），比系统默认的白底窄选项好点、不容易误触。
     * 收起来的选中项不变（simple_spinner_item）。 */
    private ArrayAdapter<String> dropdownAdapter(final String[] items) {
        // 统一用共享的 ThemedSpinnerAdapter（与 WXFY 同一份实现），
        // 文字与背景都跟随系统亮暗，避免两边各写一套又走样。
        return new ThemedSpinnerAdapter(this, items);
    }

    /** 重建模板下拉框（新建/删除模板后调）；刷新期间屏蔽 onItemSelected。 */
    private void refreshProfileSpinner() {
        updatingProfileSpinner = true;
        // 最后一项固定是「＋ 新建 AI 配置」，用来新建大模型配置
        String[] names = new String[profiles.size() + 1];
        for (int i = 0; i < profiles.size(); i++) {
            names[i] = profiles.get(i).name;
        }
        names[profiles.size()] = NEW_PROFILE_ITEM;
        ArrayAdapter<String> adapter = dropdownAdapter(names);
        spProfile.setAdapter(adapter);
        spProfile.setSelection(activeProfileIdx);
        updatingProfileSpinner = false;
    }

    /** 只有用户新建的模板能删、能改名；系统预设这两个按钮置灰（不是隐藏），
     *  保证「翻译引擎」卡片里的按钮数量始终固定（保存/删除/改名 三个）。 */
    private void refreshProfileButtons() {
        boolean custom = profiles != null && activeProfileIdx >= 0
                && activeProfileIdx < profiles.size()
                && !profiles.get(activeProfileIdx).builtin;
        // [WXFY同步] 4个UI一致性：按钮始终可见，只用 enabled 表达可用性
        btnRenameProfile.setVisibility(View.VISIBLE);
        btnDeleteProfile.setVisibility(View.VISIBLE);
        btnRenameProfile.setEnabled(custom);
        btnDeleteProfile.setEnabled(custom);
    }

    /** 保存当前模板：把界面上当前填的 API 数据存进正在用的模板（改完本来也会
     * 自动保存，这个按钮是手动确认一次，并弹个提示）。 */
    /**
     * 新建 AI 配置：下拉框最后一项「＋ 新建 AI 配置」触发。
     * 填 名称 / API 地址 / 密钥 / 模型，保存成一个自定义（非 builtin）模板并立即选中。
     * 用自绘主题弹窗（ThemedDialog），暗色模式下也能看清。
     */
    private void showNewProfileDialog() {
        try {
            final LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            final EditText etName = addField(box, "名称", "例如 我的DeepSeek");
            final EditText etUrl = addField(box, "API 地址", "例如 https://api.deepseek.com/v1");
            final EditText etKey = addField(box, "API 密钥", "sk-…");
            final EditText etModel = addField(box, "模型", "例如 deepseek-chat");
            etKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

            final android.app.Dialog dlg = new android.app.Dialog(this);
            dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(20), dp(16), dp(20), dp(12));

            TextView title = new TextView(this);
            title.setText("新建 AI 配置");
            title.setTextSize(19f);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setTextColor(cText());
            root.addView(title);

            android.widget.ScrollView scroll = new android.widget.ScrollView(this);
            scroll.addView(box, new android.widget.ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

            TextView btnCancel = new TextView(this);
            btnCancel.setText("取消");
            btnCancel.setTextSize(15f);
            btnCancel.setTextColor(cText2());
            btnCancel.setPadding(dp(20), dp(10), dp(20), dp(10));
            GradientDrawable bgCancel = new GradientDrawable();
            bgCancel.setShape(GradientDrawable.RECTANGLE);
            bgCancel.setCornerRadius(dp(22));
            bgCancel.setColor(Color.TRANSPARENT);
            bgCancel.setStroke(dp(1), cBorder2());
            btnCancel.setBackground(bgCancel);

            TextView btnOk = new TextView(this);
            btnOk.setText("创建");
            btnOk.setTextSize(15f);
            btnOk.setTypeface(Typeface.DEFAULT_BOLD);
            btnOk.setTextColor(Color.WHITE);
            btnOk.setPadding(dp(24), dp(10), dp(24), dp(10));
            GradientDrawable bgOk = new GradientDrawable();
            bgOk.setShape(GradientDrawable.RECTANGLE);
            bgOk.setCornerRadius(dp(22));
            bgOk.setColor(cAccent());
            btnOk.setBackground(bgOk);

            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            btnLp.leftMargin = dp(8);
            row.addView(btnCancel, btnLp);
            row.addView(btnOk, btnLp);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = dp(12);
            root.addView(row, rowLp);

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(cCard());
            bg.setCornerRadius(dp(18));
            root.setBackground(bg);

            dlg.setContentView(root);
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                w.setLayout(dp(320), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            dlg.show();
            if (w != null) {
                w.setLayout(dp(320), ViewGroup.LayoutParams.WRAP_CONTENT);
            }

            btnCancel.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                }
            });
            btnOk.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String name = etName.getText().toString().trim();
                    String url = etUrl.getText().toString().trim();
                    String key = etKey.getText().toString().trim();
                    String model = etModel.getText().toString().trim();
                    if (name.length() == 0) {
                        Toast.makeText(TranslateSettingsActivity.this, "先填个名称", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (url.length() == 0 || model.length() == 0) {
                        Toast.makeText(TranslateSettingsActivity.this, "API 地址和模型要填", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (ModelProfile.indexOfName(profiles, name) >= 0) {
                        Toast.makeText(TranslateSettingsActivity.this, "这个名字已经有了", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ModelProfile p = new ModelProfile(name, url, key, model, "ai", false);
                    profiles.add(p);
                    activeProfileIdx = profiles.size() - 1;
                    ModelProfile.save(TranslateSettingsActivity.this, profiles);
                    ModelProfile.saveActiveName(TranslateSettingsActivity.this, name);
                    fillApiFields(p);
                    refreshProfileSpinner();
                    refreshProfileButtons();
                    refreshEngineFields();
                    saveQuietly();
                    dlg.dismiss();
                    Toast.makeText(TranslateSettingsActivity.this, "已创建“" + name + "”", Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Throwable t) {
            Log.e("ZALO-ZH", "showNewProfileDialog fail", t);
        }
    }

    private void saveCurrentProfile() {
        try {
            saveQuietly();
            String name = (profiles != null && activeProfileIdx >= 0
                    && activeProfileIdx < profiles.size())
                    ? profiles.get(activeProfileIdx).name : "";
            Toast.makeText(this, "已保存当前模板" + (name.length() > 0 ? "“" + name + "”" : ""),
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Log.e("ZALO-ZH", "saveCurrentProfile fail", t);
        }
    }

    /** 改名：只有自定义模板能改名；系统预设改不了。 */
    private void showRenameProfileDialog() {
        if (profiles == null || profiles.isEmpty()) {
            return;
        }
        final ModelProfile p = profiles.get(activeProfileIdx);
        if (p.builtin) {
            Toast.makeText(this, "系统预设不能改名", Toast.LENGTH_SHORT).show();
            return;
        }
        // [WXFY同步] 用自绘主题弹窗：系统 AlertDialog 的浅色背景 + 暗色文字会看不清
        ThemedDialog.prompt(this, palette(), "改模板名字", p.name, "模板名称",
                "保存", new ThemedDialog.TextCallback() {
                    @Override
                    public void onText(String name) {
                        renameCurrentProfile(name);
                    }
                });
    }

    /** 把设置页的主题色打包给 ThemedDialog 用。 */
    private ThemedDialog.Palette palette() {
        return new ThemedDialog.Palette() {
            @Override
            public int card() {
                return cCard();
            }

            @Override
            public int text() {
                return cText();
            }

            @Override
            public int text2() {
                return cText2();
            }

            @Override
            public int border2() {
                return cBorder2();
            }

            @Override
            public int accent() {
                return cAccent();
            }
        };
    }

    private void renameCurrentProfile(String name) {
        if (name.length() == 0) {
            Toast.makeText(this, "先填个名字", Toast.LENGTH_SHORT).show();
            return;
        }
        ModelProfile p = profiles.get(activeProfileIdx);
        if (!name.equals(p.name) && ModelProfile.indexOfName(profiles, name) >= 0) {
            Toast.makeText(this, "这个名字已经有了", Toast.LENGTH_SHORT).show();
            return;
        }
        p.name = name;
        ModelProfile.save(this, profiles);
        ModelProfile.saveActiveName(this, name);
        refreshProfileSpinner();
        refreshProfileButtons();
        Toast.makeText(this, "已改名“" + name + "”", Toast.LENGTH_SHORT).show();
    }

    private void deleteCurrentProfile() {
        if (profiles == null || profiles.isEmpty()) {
            return;
        }
        ModelProfile p = profiles.get(activeProfileIdx);
        if (p.builtin) {
            Toast.makeText(this, "系统预设不能删", Toast.LENGTH_SHORT).show();
            return;
        }
        profiles.remove(activeProfileIdx);
        ModelProfile.save(this, profiles);
        activeProfileIdx = 0;
        ModelProfile.saveActiveName(this, profiles.get(0).name);
        fillApiFields(profiles.get(0));
        refreshProfileSpinner();
        refreshProfileButtons();
        refreshEngineFields();
        saveQuietly();
        Toast.makeText(this, "已删除，切回“" + profiles.get(0).name + "”",
                Toast.LENGTH_SHORT).show();
    }

    /** 目标语代码 -> 下拉框位置，找不到默认 0（中文）。 */
    private static int indexOfTargetLang(String code) {
        if (code != null) {
            for (int i = 0; i < TranslateConfig.TARGET_LANGS.length; i++) {
                if (TranslateConfig.TARGET_LANGS[i][0].equals(code)) {
                    return i;
                }
            }
        }
        return 0;
    }

    private void load() {
        TranslateConfig cfg = TranslateConfig.loadForSettings(this);
        profiles = ModelProfile.load(this);
        if (profiles.isEmpty()) {
            // 首次升级：建系统预设，并把当前已保存的扁平配置认领进去。
            profiles = ModelProfile.defaults();
            int match = ModelProfile.indexOfValue(profiles, cfg.baseUrl, cfg.model);
            if (match >= 0 && "ai".equals(profiles.get(match).engine)) {
                activeProfileIdx = match;
                ModelProfile p = profiles.get(match);
                p.apiKey = cfg.apiKey;
            } else {
                profiles.add(new ModelProfile("我的配置", cfg.baseUrl, cfg.apiKey,
                        cfg.model, "ai", false));
                activeProfileIdx = profiles.size() - 1;
            }
            ModelProfile.save(this, profiles);
            ModelProfile.saveActiveName(this, profiles.get(activeProfileIdx).name);
        } else {
            activeProfileIdx = ModelProfile.indexOfName(profiles,
                    ModelProfile.loadActiveName(this));
            if (activeProfileIdx < 0) {
                activeProfileIdx = 0;
            }
        }
        fillApiFields(profiles.get(activeProfileIdx));
        // 提示词全局共用：从扁平配置读，切换模板时不动。
        etCustomPrompt.setText(cfg.customPrompt);
        cbEnabled.setChecked(cfg.enabled);
        cbUiLocalize.setChecked(cfg.uiLocalize);
        spTargetLang.setSelection(indexOfTargetLang(cfg.incomingTargetLang));
        spOutgoingLang.setSelection(indexOfTargetLang(cfg.outgoingTargetLang));
        cbInputKeepOriginal.setChecked(cfg.inputKeepOriginal);
        // 存档开关独立于翻译配置，单独读
        cbArchive.setChecked(MessageArchive.isEnabled(this));
        lastCfg = cfg;
        refreshProfileSpinner();
        refreshProfileButtons();
        refreshEngineFields();
        refreshStatus(cfg);
        saveQuietly(); // 把当前模板的值同步写进扁平配置，保证 hook 侧读到的是当前模板
    }

    /**
     * 勾选/下拉改完立即保存（不用再翻到底点保存；文字框失焦时也保存）。
     * 必须在 load() 之后挂，否则 load() 里的 setChecked/setSelection
     * 会触发监听，把还没填好的值写回去。
     */
    private void attachAutoSave() {
        android.widget.CompoundButton.OnCheckedChangeListener autoSaveCheck =
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean c) {
                        saveQuietly();
                    }
                };
        cbEnabled.setOnCheckedChangeListener(autoSaveCheck);
        cbUiLocalize.setOnCheckedChangeListener(autoSaveCheck);
        cbInputKeepOriginal.setOnCheckedChangeListener(autoSaveCheck);
        // 存档开关：只写它自己的 prefs，不进翻译配置
        cbArchive.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                        MessageArchive.setEnabled(TranslateSettingsActivity.this, checked);
                    }
                });
        spTargetLang.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                saveQuietly();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        });
        spOutgoingLang.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                saveQuietly();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        });
        spProfile.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (updatingProfileSpinner) {
                    return;
                }
                if (pos >= profiles.size()) {
                    // 选中了「＋ 新建 AI 配置」：弹新建对话框，并把下拉恢复到当前模板
                    spProfile.setSelection(activeProfileIdx);
                    showNewProfileDialog();
                    return;
                }
                switchProfile(pos);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        });
        View.OnFocusChangeListener autoSaveText = new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (!hasFocus) {
                    saveQuietly();
                }
            }
        };
        etBaseUrl.setOnFocusChangeListener(autoSaveText);
        etApiKey.setOnFocusChangeListener(autoSaveText);
        etModel.setOnFocusChangeListener(autoSaveText);
        etCustomPrompt.setOnFocusChangeListener(autoSaveText);
        // 文字框“每次修改自动保存”：输入停 500ms 后静默保存一次（失焦保存仍保留）。
        // 监听挂在 load() 之后，load 时的 setText 不会误触发。
        TextWatcher autoSaveWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                scheduleAutoSave();
            }
        };
        etBaseUrl.addTextChangedListener(autoSaveWatcher);
        etApiKey.addTextChangedListener(autoSaveWatcher);
        etModel.addTextChangedListener(autoSaveWatcher);
        etCustomPrompt.addTextChangedListener(autoSaveWatcher);
    }

    /** 安排一次防抖自动保存：500ms 内再有输入就顺延，避免每敲一字写一次磁盘。 */
    private void scheduleAutoSave() {
        autoSaveHandler.removeCallbacks(autoSaveRunnable);
        autoSaveHandler.postDelayed(autoSaveRunnable, 500);
    }

    /** 静默保存：写配置 + 刷新状态，不弹 Toast（供勾选/失焦自动保存用）。
     * 绝不抛异常：自动保存由失焦/输入/切换等多处触发，任何一步出问题都只记
     * 日志，不能把设置页弄崩（调试按钮点一下就退出页面，疑似就是某次自动
     * 保存抛了未捕获异常）。设置页进程里 XposedBridge.log 是空实现，
     * 所以这里用 android.util.Log，崩溃栈才能进 logcat。 */
    private void saveQuietly() {
        try {
            saveInternal();
        } catch (Throwable t) {
            Log.e("ZALO-ZH", "saveQuietly fail", t);
        }
    }

    /**
     * “测试当前 API”：用界面上当前填的值，后台调一次翻译。
     * 成功显示“当前api配置能正常使用”，失败直接显示原因（连接失败 / API 地址有误 / 找不到模型 / API 错误）。
     * 全程 try/catch：测试绝不能把设置页弄崩——点一下就退出页面是 bug，
     * 无论哪一步抛异常都只弹提示、恢复按钮，不退出。
     */
    private void testApi() {
        try {
            final TranslateConfig cfg = new TranslateConfig();
            cfg.baseUrl = etBaseUrl.getText().toString().trim();
            cfg.apiKey = etApiKey.getText().toString().trim();
            cfg.model = etModel.getText().toString().trim();
            cfg.customPrompt = etCustomPrompt.getText().toString().trim();
            // 引擎随当前模板走：免费引擎不检查 API 配置，直接测。
            if (profiles != null && activeProfileIdx >= 0 && activeProfileIdx < profiles.size()) {
                cfg.engine = profiles.get(activeProfileIdx).engine;
            }
            if ("ai".equals(cfg.engine) && !cfg.hasApi()) {
                Toast.makeText(this, "请先填 API 地址和模型",
                        Toast.LENGTH_LONG).show();
                return;
            }
            btnTestApi.setEnabled(false);
            btnTestApi.setText("测试中…");
            Log.d("ZALO-ZH", "testApi thread start, engine=" + cfg.engine);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    // [WXFY同步] 绑定 NOT_VPN 蜂窝网络（蜂窝下默认网络被VPN接管时国内API不通）
                    NetBind.bind(TranslateSettingsActivity.this);
                    String out = null;
                    try {
                        // [WXFY同步] 只测当前模板的引擎，不做 failover。
                        //   之前用 TransRouter.translate() 会串到 bing/mymemory 等免费引擎，
                        //   导致「自己的 API 根本没配好，但测试显示能用」—— 那是假测试。
                        out = TransRouter.translatePrimaryOnly(
                                cfg, "你好，请问这个多少钱？", "zh", "vi", null);
                    } catch (Throwable t) {
                        Log.e("ZALO-ZH", "testApi translate fail", t);
                    }
                    final String fOut = out;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                String route = TransRouter.primaryRoute();
                                Log.d("ZALO-ZH", "testApi result out="
                                        + (fOut != null ? "ok" : "null")
                                        + " lastError=" + LlmClient.lastError
                                        + " primaryRoute=" + route);
                                btnTestApi.setEnabled(true);
                                btnTestApi.setText("测试当前 API");
                                if (fOut != null) {
                                    // [WXFY同步] 结果写入 tvStatus 状态栏（Toast 在后台/虚拟屏会被吞）
                                    tvStatus.setText("当前模板可用（引擎 " + route + "）：" + fOut);
                                    Toast.makeText(TranslateSettingsActivity.this,
                                            "当前模板配置能正常使用", Toast.LENGTH_LONG).show();
                                } else {
                                    String reason = LlmClient.lastError;
                                    String msg = reason != null ? reason
                                            : "请检查 API 地址、密钥、模型与网络";
                                    // [WXFY同步] 失败也写入状态栏
                                    tvStatus.setText("当前模板不可用：" + msg);
                                    Toast.makeText(TranslateSettingsActivity.this,
                                            "当前模板不可用：" + msg, Toast.LENGTH_LONG).show();
                                }
                            } catch (Throwable t) {
                                try {
                                    btnTestApi.setEnabled(true);
                                    btnTestApi.setText("测试当前 API");
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    });
                }
            }).start();
        } catch (Throwable t) {
            try {
                btnTestApi.setEnabled(true);
                btnTestApi.setText("测试当前 API");
            } catch (Throwable ignored) {
            }
            try {
                Toast.makeText(this, "测试失败：" + t, Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
            }
            Log.e("ZALO-ZH", "testApi fail", t);
        }
    }

    private void saveInternal() {
        TranslateConfig cfg = new TranslateConfig();
        cfg.baseUrl = etBaseUrl.getText().toString().trim();
        cfg.apiKey = etApiKey.getText().toString().trim();
        cfg.model = etModel.getText().toString().trim();
        if (cfg.model.length() == 0) {
            cfg.model = TranslateConfig.DEFAULT_MODEL;
        }
        cfg.enabled = cbEnabled.isChecked();
        cfg.uiLocalize = cbUiLocalize.isChecked();
        int targetPos = spTargetLang.getSelectedItemPosition();
        if (targetPos >= 0 && targetPos < TranslateConfig.TARGET_LANGS.length) {
            cfg.incomingTargetLang = TranslateConfig.TARGET_LANGS[targetPos][0];
        }
        int outgoingPos = spOutgoingLang.getSelectedItemPosition();
        if (outgoingPos >= 0 && outgoingPos < TranslateConfig.TARGET_LANGS.length) {
            cfg.outgoingTargetLang = TranslateConfig.TARGET_LANGS[outgoingPos][0];
        }
        cfg.customPrompt = etCustomPrompt.getText().toString().trim();
        cfg.inputKeepOriginal = cbInputKeepOriginal.isChecked();
        // 引擎随当前模板走；同时把界面上的值存回当前模板（各模板独立保存自己的 API 数据）。
        if (profiles != null && activeProfileIdx >= 0 && activeProfileIdx < profiles.size()) {
            ModelProfile p = profiles.get(activeProfileIdx);
            cfg.engine = p.engine;
            p.baseUrl = cfg.baseUrl;
            p.apiKey = cfg.apiKey;
            p.model = cfg.model;
            ModelProfile.save(this, profiles);
        }
        cfg.saveForSettings(this);
        // [WXFY同步] 配置变了必须清 TransRouter 缓存，否则命中旧引擎/旧提示词的译文
        TransRouter.clearCache();
        lastCfg = cfg;
        refreshStatus(cfg);
    }

    /** 状态栏：当前引擎/翻译状态。绝不抛异常（由自动保存多处调用）。 */
    private void refreshStatus(TranslateConfig cfg) {
        try {
            refreshStatusInner(cfg);
        } catch (Throwable t) {
            Log.e("ZALO-ZH", "refreshStatus fail", t);
        }
    }

    private void refreshStatusInner(TranslateConfig cfg) {
        StringBuilder sb = new StringBuilder();
        String engineName = (profiles != null && activeProfileIdx >= 0
                && activeProfileIdx < profiles.size())
                ? profiles.get(activeProfileIdx).name : null;
        if (cfg.engine != null && !"ai".equals(cfg.engine)) {
            sb.append("状态：当前引擎 ").append(engineName != null ? engineName : cfg.engine)
              .append("（免费，不用配置），")
              .append(cfg.enabled ? "收到的自动翻成" + TranslateConfig.targetLangName(cfg.incomingTargetLang) + "；" : "收到的不自动翻；")
              .append("输入框点“译”，翻译为默认语言。");
        } else if (!cfg.hasApi()) {
            sb.append("状态：未填 API 地址或密钥，翻译功能暂不可用。");
        } else {
            sb.append("状态：已配置 ").append(cfg.model).append("，")
              .append(cfg.enabled ? "收到的自动翻成" + TranslateConfig.targetLangName(cfg.incomingTargetLang) + "；" : "收到的不自动翻；")
              .append("输入框点“译”，翻译为默认语言。");
        }
        // API 地址非 https：密钥明文传输，警告但不强制拦截。
        if (cfg.baseUrl != null && cfg.baseUrl.length() > 0
                && !cfg.baseUrl.startsWith("https://")) {
            sb.append("\n⚠ API 地址不是 https，密钥将明文传输，建议改成 https 地址。");
        }
        sb.append("\nZalo系统汉化").append(cfg.uiLocalize ? "开。" : "关。");
        tvStatus.setText(sb.toString());
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    /** 分区卡片：白底 + 浅灰边框 + 圆角，替代原来光秃秃的平铺。 */
    private LinearLayout newCard(LinearLayout root) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cCard());
        bg.setStroke(dp(1), cBorder());
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        root.addView(card, lp);
        return card;
    }

    /** 下拉框外框：白底 + 浅灰边框 + 圆角，让下拉菜单在卡片里一眼能看到。
     * 只包外框，下拉框本身保持默认样式（小箭头还在）。 */
    private LinearLayout borderedWrap(View child) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cCard());
        bg.setStroke(dp(1), cBorder2());
        bg.setCornerRadius(dp(8));
        wrap.setBackground(bg);
        wrap.setPadding(dp(4), dp(2), dp(4), dp(2));
        wrap.addView(child, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    /** 输入框统一样式：白底 + 浅灰边框 + 圆角，文字 16sp（和下拉菜单、卡片标题一致；
     * 之前没指定字号，提示词框的文字比页面其他地方小，看着不匹配）。 */
    private void styleField(EditText et) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cCard());
        bg.setStroke(dp(1), cBorder2());
        bg.setCornerRadius(dp(8));
        et.setBackground(bg);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        et.setTextColor(cText());
        et.setHintTextColor(cHint());
    }

    /** 主按钮：Zalo 蓝底白字 + 圆角（测试当前 API）。
     * 默认 Button 有 48dp 最小高度，太高；去掉最小高度、收窄上下内边距。 */
    private void stylePrimary(Button b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cAccent());
        bg.setCornerRadius(dp(8));
        b.setBackground(bg);
        b.setTextColor(cCard());
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
    }

    /** 次按钮：白底 + 灰边框 + 圆角（保存当前模板、改名、删除）。
     * 默认 Button 有 48dp 最小高度，比上面的下拉菜单高出一截、还贴得太近容易误触；
     * 这里去掉最小高度、收窄上下内边距，让三个按钮和下拉菜单一样高。 */
    private void styleSecondary(Button b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cCard());
        bg.setStroke(dp(1), cBorder2());
        bg.setCornerRadius(dp(8));
        b.setBackground(bg);
        b.setTextColor(cText2());
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(8), dp(6), dp(8), dp(6));
    }

    /** 状态框：浅灰底 + 浅灰边框 + 圆角。调试卡里的状态文字放这里，和按钮分开。 */
    private LinearLayout statusBox(View child) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cStatus());
        bg.setStroke(dp(1), cBorder2());
        bg.setCornerRadius(dp(8));
        wrap.setBackground(bg);
        wrap.setPadding(dp(12), dp(10), dp(12), dp(10));
        wrap.addView(child, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    /** MATCH_PARENT + WRAP_CONTENT，带上边距（下拉菜单和下面一排按钮之间留空防误触）。 */
    private LinearLayout.LayoutParams topMarginLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private void addTitle(LinearLayout root, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(cAccent());
        tv.setPadding(0, dp(8), 0, dp(4));
        root.addView(tv);
    }

    /** 卡片内的小节标题（语言卡里“默认译文语言”“‘译’按钮默认翻译”两节用）。 */
    private void addSubLabel(LinearLayout root, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(cText2());
        tv.setPadding(0, dp(8), 0, dp(2));
        root.addView(tv);
    }

    /** 大号卡片标题（看/说两张卡用，20sp，比其他卡片标题大一号）。 */
    private void addBigTitle(LinearLayout root, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(cAccent());
        tv.setPadding(0, dp(8), 0, dp(4));
        root.addView(tv);
    }

    private void addHint(LinearLayout root, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTextColor(cHint());
        tv.setPadding(0, 0, 0, dp(8));
        root.addView(tv);
    }

    private EditText addField(LinearLayout root, String label, String hint) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(cText2());
        tv.setPadding(0, dp(8), 0, dp(2));
        root.addView(tv);
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setSingleLine(true);
        styleField(et);
        root.addView(et, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return et;
    }

    private CheckBox addCheck(LinearLayout root, String text) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextColor(cText());
        root.addView(cb);
        return cb;
    }
}
