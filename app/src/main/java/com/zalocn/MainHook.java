package com.zalocn;

import android.app.Application;
import android.content.Context;
import android.content.res.Resources;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Zalo 界面汉化模块（纯 UI 字符串替换，不触碰网络与账号数据）。
 *
 * 原理：Zalo 的界面文本几乎全部来自资源表（resources.arsc），读取路径统一经过
 * Resources.getText(int)/getQuantityText(int,int)。本模块 hook 这些方法，
 * 按资源 ID 惰性解析资源名，命中翻译表则直接返回中文。
 * 兼容 LSPosed 资源钩子开启（XResources 覆写）与关闭（基础 Resources）两种情形。
 */
public class MainHook implements IXposedHookLoadPackage {

    static final String PKG = "com.zing.zalo";
    static final String TAG = "[ZALO-ZH]";
    static final String ASSET = "assets/translations.json";

    /** 资源名 -> 中文 */
    private static volatile Map<String, String> zhByName;

    /**
     * 当前是否为「越南语模式」。
     *
     * Zalo 自带语言切换：切到越南语时，界面应当保持越南语原文，不能汉化。
     * 该标志只允许由 Zalo 自身资源（id >= 0x7f000000）的读取来更新，
     * 避免系统资源（framework）把标志刷掉。
     *
     * 初值为 true（先按「越南语、不翻译」处理）：进程刚启动时 Resources 配置
     * 可能还是 Zalo 默认的越南语，若此时就放行翻译，越南语模式下会漏出中文。
     * 一旦读到英文配置（非 vi），立刻置 false，此后正常汉化。
     */
    static volatile boolean viMode = true;

    /**
     * 资源层已经确认「确实翻出了中文」。
     *
     * 用于兜底：极少数机型上 app 资源读取的时序不稳，viMode 可能短暂为 true，
     * 此时只要资源层已经成功翻译过（说明当前就是中文模式），文本层就照常翻译。
     */
    static volatile boolean zhModeProven = false;

    /** 越南语模式日志只打一次，避免刷屏。 */
    static volatile boolean viModeLogged;

    /** 硬编码界面文本（不走资源系统）原文 -> 中文 */
    private static final Map<String, String> HARDCODED = new HashMap<String, String>();
    static {
        HARDCODED.put("zBusiness", "企业工具");
        HARDCODED.put("zCloud", "云端存储");
        HARDCODED.put("My Documents", "我的文档");
        // 个人主页顶部卡片（Zalo 里是写死在代码中的，不在资源表）
        HARDCODED.put("My photos", "我的照片");
        HARDCODED.put("My Photos", "我的照片");
        HARDCODED.put("My videos", "我的视频");
        HARDCODED.put("My Videos", "我的视频");
        HARDCODED.put("Most liked", "最多点赞");
        HARDCODED.put("Most Liked", "最多点赞");
        HARDCODED.put("Story archive", "瞬间归档");
        HARDCODED.put("QR Wallet", "QR 钱包");
        HARDCODED.put("Expand connections with professional account", "连接专业账号，拓展人脉");
        HARDCODED.put("Data storage space on the cloud", "云端数据存储空间");
        HARDCODED.put("Keep important QR codes", "保存重要的 QR 码");
        HARDCODED.put("Account and security", "账户与安全");
        HARDCODED.put("Privacy", "隐私");
        HARDCODED.put("Data on device", "设备上的数据");
        HARDCODED.put("Text message backup", "文字消息备份");
        HARDCODED.put("Notifications", "通知");
        HARDCODED.put("Messages", "消息");
        HARDCODED.put("Calls", "通话");
        HARDCODED.put("Timeline", "动态");
        HARDCODED.put("Contacts", "联系人");
        HARDCODED.put("Theme and language", "主题与语言");
        HARDCODED.put("About Zalo", "关于 Zalo");
        HARDCODED.put("Contact support", "联系支持");
        HARDCODED.put("Switch account", "切换账号");
        HARDCODED.put("Log out", "退出登录");
        HARDCODED.put("Phone number", "手机号");
        HARDCODED.put("Email", "邮箱");
        HARDCODED.put("My QR code", "我的二维码");
        HARDCODED.put("Security", "安全");
        HARDCODED.put("Security checkup", "安全检查");
        HARDCODED.put("Your account is protected", "您的账户已受保护");
        HARDCODED.put("Lock Zalo", "锁定 Zalo");
        HARDCODED.put("Login", "登录");
        HARDCODED.put("Log in", "登录");
        HARDCODED.put("Create new account", "创建新账号");
        HARDCODED.put("REGISTER", "注册");
        HARDCODED.put("SHOW", "显示");
        HARDCODED.put("Password", "密码");
        HARDCODED.put("Recover password", "恢复密码");
        HARDCODED.put("FAQ", "常见问题");
        HARDCODED.put("Phone number or username", "电话号码或用户名");
        HARDCODED.put("Enter password", "输入密码");
        HARDCODED.put("Login with password", "密码登录");
        HARDCODED.put("Continue", "继续");
        HARDCODED.put("2-factor authentication", "两步验证");
        HARDCODED.put("Extra protection layers for your account when logging in on new devices", "在新设备登录时为您提供额外账户保护");
        HARDCODED.put("Logged-in devices", "已登录设备");
        HARDCODED.put("Manage devices you have used to log into Zalo", "管理您用于登录 Zalo 的设备");
        HARDCODED.put("Password", "密码");
        HARDCODED.put("Delete account", "删除账户");

        // ---- 安全检查页（ZInstant 服务器下发 UI）----
        // tab
        HARDCODED.put("Status", "状态");
        HARDCODED.put("History", "历史");
        // 顶部状态卡
        HARDCODED.put("Security status: Strong", "安全状态：强");
        HARDCODED.put("Security status:", "安全状态：");
        HARDCODED.put("Strong", "强");
        HARDCODED.put("No security issues", "没有安全问题");
        HARDCODED.put("Other logged in devices", "其他已登录设备");
        // 检查项
        HARDCODED.put("2-factor authentication", "两步验证");
        HARDCODED.put("Account verification", "账户验证");
        HARDCODED.put("Zalo version", "Zalo 版本");
        HARDCODED.put("Security notice and tips", "安全通知与提示");
        HARDCODED.put("Data processing notice", "数据处理通知");
        HARDCODED.put("It's safer to scan the QR code to log in on Zalo", "扫描二维码登录 Zalo 更安全");
        HARDCODED.put("Security check: Handle cases that can cause account loss", "安全检查：处理可能导致账号丢失的情况");
        HARDCODED.put("Handling warnings about fraudulent links on Zalo", "处理 Zalo 上的欺诈链接警告");
        HARDCODED.put("Data usage settings", "数据使用设置");
        HARDCODED.put("Want to learn more? View on Zalo Help", "想了解更多？在 Zalo 帮助中查看");
        // 展开子项
        HARDCODED.put("On", "已开启");
        HARDCODED.put("Verified", "已验证");
        HARDCODED.put("Zalo will require extra verification when your account is logged in on unknown devices.",
                "当您的账户在新设备上登录时，Zalo 将要求额外验证。");
        HARDCODED.put("You will get priority support for account-related issues", "您将获得账户相关问题的优先支持");
        // 前缀匹配（服务器数据可能带变量/拼接，如 "Phone number +16173759368"）
        HARDCODED.put("Phone number ", "手机号 ");
        HARDCODED.put("Security status: ", "安全状态：");
        // 个人信息子页面
        HARDCODED.put("Personal Information", "个人信息");
        HARDCODED.put("Zalo name", "Zalo 名称");
        HARDCODED.put("Birthday", "生日");
        HARDCODED.put("Gender", "性别");
        HARDCODED.put("Male", "男");
        HARDCODED.put("Edit", "编辑");
    }

    /** 资源 ID -> 中文（惰性填充） */
    private static final Map<Integer, String> zhById = new HashMap<Integer, String>();

    /** 已解析但无翻译的资源 ID（避免重复解析） */
    private static final Set<Integer> checkedIds = new HashSet<Integer>();

    /** 英文原文 -> 中文（绕过资源路径的 setText/setHint/ZInstant 兜底） */
    private static volatile Map<String, String> zhByEn;

    /** 越南语原文 -> 中文 */
    private static volatile Map<String, String> zhByVi;

    /**
     * 界面汉化总开关（设置页“启用界面汉化”）。
     * Zalo 进程启动时从配置读一次；改完要强停 Zalo 再重开才生效。
     * 默认开（模块原来的汉化一直是开着的，老用户升级后行为不变）。
     */
    static volatile boolean uiLocalize = true;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        // 全局防御：模块任何初始化异常都只记日志，绝不让异常外抛导致
        // LSPosed 崩溃 / Zalo 进程崩溃 / 框架回退未激活状态。
        try {
            initHook(lpparam);
        } catch (Throwable t) {
            XposedBridge.log(TAG + " initHook failed (isolated): " + t);
        }
    }

    /**
     * 宿主 Context 就绪后的回调：此时才能跨进程问模块进程要配置。
     *
     * 【为什么要延迟重试】
     *   Vector 的 initHook 跑在 Application 创建之前（实测 hostCtx=false），
     *   这时读配置必然失败（拿不到宿主 Context）。
     *   Application.attachBaseContext / onCreate 的 hook 又可能因为
     *   「注册得太晚」而错过（这两个方法在 initHook 之前就调完了）。
     *   所以这里挂一个后台重试：每隔一小段时间试一次，拿到配置为止。
     *
     * 【为什么要刷新 uiLocalize】
     *   启动时读到的 uiLocalize 是默认值（true），
     *   用户在设置页关掉汉化后，Zalo 进程必须能读到真实值。
     */
    private void onHostContextReady() {
        try {
            refreshConfigFromBridge();
        } catch (Throwable t) {
            XposedBridge.log(TAG + " refresh config from bridge fail: " + t);
        }
    }

    /**
     * 后台重试：拿到真实配置为止。
     *
     * ⚠ 只在后台线程跑，且 HostConfigBridge.read() 内部已保证：
     *   · 不在主线程做同步跨进程调用；
     *   · 同一时刻只有一个刷新在跑（refreshing 标志）。
     *   不会造成 UI 卡顿。
     */
    private void refreshConfigFromBridge() {
        try {
            new Thread(new Runnable() {
                public void run() {
                    for (int i = 0; i < 20; i++) {
                        try {
                            Thread.sleep(500L);
                            if (HostContext.get() == null) {
                                continue;
                            }
                            // read() 在后台线程会真正同步取一次配置
                            if (HostConfigBridge.read() == null) {
                                continue;
                            }
                            boolean v = TranslateConfig.loadForHook().uiLocalize;
                            if (v != uiLocalize) {
                                uiLocalize = v;
                            }
                            // 撤回气泡显示原文的开关（设置页「撤回信息抓取」）
                            Map<String, String> cfgMap = HostConfigBridge.read();
                            if (cfgMap != null) {
                                String ro = cfgMap.get("recallOriginal");
                                if (ro != null) {
                                    RecallOriginal.setEnabled("true".equals(ro));
                                }
                            }
                            XposedBridge.log(TAG + " config refreshed from bridge, uiLocalize=" + uiLocalize);
                            return;
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + " config refresh retry fail: " + t);
                            return;
                        }
                    }
                    XposedBridge.log(TAG + " config refresh give up after 20 tries");
                }
            }).start();
        } catch (Throwable t) {
            XposedBridge.log(TAG + " start refresh thread fail: " + t);
        }
    }

    private void initHook(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!PKG.equals(lpparam.packageName)) {
            return;
        }
        // 先把宿主 Context 存下来：ConfigBridge 跨进程问配置时要用。
        //
        // ⚠ Vector 的 LoadPackageParam 没有 appContext 字段（只有 appInfo），
        //   标准 Xposed API 才有。直接写 lpparam.appContext 会编译期通过、
        //   运行期抛 NoSuchFieldError（实测 initHook failed）。
        //   所以用反射取，取不到就等 Application 创建后再补。
        try {
            java.lang.reflect.Field f = lpparam.getClass().getField("appContext");
            Object o = f.get(lpparam);
            if (o instanceof android.content.Context) {
                HostContext.set((android.content.Context) o);
            }
        } catch (Throwable ignored) {
        }
        // 先 hook Application 的生命周期拿宿主 Context：
        // ConfigBridge 跨进程问配置时要用（Zalo 进程读不到模块 prefs）。
        // 必须排在读配置之前，否则第一次读到的还是默认值。
        //
        // ⚠ Vector 的 LoadPackageParam 没有 appContext 字段（只有 appInfo），
        //   标准 Xposed API 才有，直接写 lpparam.appContext 会运行期抛
        //   NoSuchFieldError（实测 initHook failed: No field appContext）。
        //   所以 Context 只能从 Application 实例上拿。
        try {
            // attachBaseContext 声明在 ContextWrapper，不在 Application 上。
            // Vector 的 legacy 桥只在目标类自身查找，findAndHookMethod 会抛
            // NoSuchMethodError；用 HookUtil 沿父类链找。
            if (!HookUtil.hookDeep(Application.class, "attachBaseContext",
                    new Class<?>[]{Context.class}, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object self = param.thisObject;
                                if (self instanceof Context) {
                                    HostContext.set((Context) self);
                                    onHostContextReady();
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    })) {
                XposedBridge.log(TAG + " attachBaseContext not found (non-fatal)");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " attachBaseContext hook fail: " + t);
        }

        // 兜底：onCreate 一定发生在 hook 注册之后，比 attachBaseContext 更可靠。
        try {
            HookUtil.hookDeep(Application.class, "onCreate",
                    new Class<?>[]{}, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object self = param.thisObject;
                                if (self instanceof Context) {
                                    HostContext.set((Context) self);
                                    onHostContextReady();
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(TAG + " Application.onCreate hook fail: " + t);
        }

        loadTranslations();

        // 界面汉化开关：Zalo 进程启动时读一次（MessageHook 同样在启动时读配置，
        // 同一路子，已验证可行）。读失败默认开，不影响原有汉化。
        try {
            uiLocalize = TranslateConfig.loadForHook().uiLocalize;
            XposedBridge.log(TAG + " uiLocalize=" + uiLocalize);
        } catch (Throwable t) {
            XposedBridge.log(TAG + " uiLocalize config read fail, default true: " + t);
        }
        // 启动时读不到配置很正常（Application 还没创建）：
        // 后台重试，拿到真实配置为止。
        refreshConfigFromBridge();

        hookTextGetter(Resources.class, "getText", int.class);
        hookTextGetter(Resources.class, "getQuantityText", int.class, int.class);
        hookTextGetter(Resources.class, "getText", int.class, Resources.Theme.class);
        hookTextGetter(Resources.class, "getString", int.class);

        // 2.7.0 消息实时翻译（第一批 6 个功能）：ChatRow.setMessage 注入译文、
        // 长按菜单切换原文/译文/待办、发送键自动翻中文为越语、长按发送键调快捷短语。
        // 各子 hook 内部各自 try/catch，失败不影响汉化 hook。
        MessageHook.install(lpparam);

        // LSPosed 资源钩子开启时应用内 Resources 实为 XResources，其覆写了 getText/getQuantityText，
        // 基础类 hook 不会命中，需同时对 XResources 挂钩（类存在时才会命中，无副作用）。
        try {
            Class<?> xres = Class.forName("android.content.res.XResources");
            hookTextGetter(xres, "getText", int.class);
            hookTextGetter(xres, "getText", int.class, CharSequence.class);
            hookTextGetter(xres, "getQuantityText", int.class, int.class);
            XposedBridge.log(TAG + " XResources hooks installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " XResources not present, base Resources hooks only: " + t);
        }

        // 兜底：Zalo 部分界面文本（如"我"页 zBusiness/zCloud/My Documents/QR Wallet 主标题）
        // 硬编码在 Java 代码中，不走 Resources.getText。hook TextView.setText(CharSequence)，
        // 精确匹配已知英文原文并替换。仅对完全一致的字符串生效，避免误伤。
        try {
            XposedHelpers.findAndHookMethod(TextView.class, "setText", CharSequence.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Object arg = param.args[0];
                                if (arg != null) {
                                    String s = arg.toString();
                                    String zh = lookupSource(s);
                                    if (zh != null && !zh.equals(s)) {
                                        param.args[0] = zh;
                                    }
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " setText hook error: " + t);
                            }
                        }
                    });
            // zdesign.Button 覆写的是双参 setText(CharSequence, BufferType)，单参 hook 不命中，补双参。
            XposedHelpers.findAndHookMethod(TextView.class, "setText", CharSequence.class, TextView.BufferType.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Object arg = param.args[0];
                                if (arg != null) {
                                    String s = arg.toString();
                                    String zh = lookupSource(s);
                                    if (zh != null && !zh.equals(s)) {
                                        param.args[0] = zh;
                                    }
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " setText2 hook error: " + t);
                            }
                        }
                    });
            // EditText 提示文本（如登录页 "Password"）走 setHint，补 hook。
            XposedHelpers.findAndHookMethod(TextView.class, "setHint", CharSequence.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                Object arg = param.args[0];
                                if (arg != null) {
                                    String s = arg.toString();
                                    String zh = lookupSource(s);
                                    if (zh != null && !zh.equals(s)) {
                                        param.args[0] = zh;
                                    }
                                }
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + " setHint hook error: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG + " TextView.setText/setHint hook installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " TextView.setText hook fail: " + t);
        }

        // 安全检查页等 ZInstant（服务器下发动态 UI）文本：不走 Resources/TextView，
        // 文本存在 ZOMText -> ZOMTextSpan[].text 中。hook prepareTextLayout 在渲染前
        // 遍历 span 并精确替换为中文。仅替换完全一致的字符串，不触碰网络/数据。
        hookZinstantText(lpparam);

        int size = zhByName == null ? -1 : zhByName.size();
        XposedBridge.log(TAG + " module loaded, translations: " + size);
    }

    /** ZInstant 文本节点替换：ZOMText / ZOMText2 的 prepareTextLayout 入口。 */
    private static void hookZinstantText(XC_LoadPackage.LoadPackageParam lpparam) {
        String[][] targets = {
                {"com.zing.zalo.zinstant.zom.node.ZOMText", "mParagraph"},
                {"com.zing.zalo.zinstant.zom.node.ZOMText2", "mSpans"},
        };
        for (String[] target : targets) {
            final String clsName = target[0];
            final String fieldName = target[1];
            try {
                final Class<?> clazz = Class.forName(clsName, false, lpparam.classLoader);
                XposedHelpers.findAndHookMethod(clazz, "prepareTextLayout",
                        float.class, int.class, float.class, int.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                try {
                                    Object self = param.thisObject;
                                    Object[] spans = (Object[]) getFieldValue(self, fieldName);
                                    if (spans != null) {
                                        for (Object span : spans) {
                                            if (span != null) {
                                                translateSpan(span);
                                            }
                                        }
                                    }
                                } catch (Throwable t) {
                                    XposedBridge.log(TAG + " zinstant " + clazz.getSimpleName() + " error: " + t);
                                }
                            }
                        });
                XposedBridge.log(TAG + " ZInstant hook installed: " + clazz.getSimpleName());
            } catch (Throwable t) {
                XposedBridge.log(TAG + " ZInstant hook fail " + clsName + ": " + t);
            }
        }
    }

    /** 原生反射读取字段（桩类不含 getObjectField，故自实现）。 */
    private static Object getFieldValue(Object obj, String name) throws Exception {
        java.lang.reflect.Field f = obj.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(obj);
    }

    /**
     * 替换 ZInstant 文本 span 的 text 字段。
     * 1) 精确匹配 HARDCODED；
     * 2) 前缀匹配（用于服务器拼接数据，如 "Phone number +16173759368"、"Security status: Strong"）。
     * 仅替换已收录的已知前缀，避免误伤。
     */
    private static void translateSpan(Object span) {
        try {
            java.lang.reflect.Field f = span.getClass().getDeclaredField("text");
            f.setAccessible(true);
            Object v = f.get(span);
            if (v == null) {
                return;
            }
            String s = v.toString();
            String zh = lookupSource(s);
            if (zh == null) {
                zh = prefixMatch(s);
            }
            if (zh != null && !zh.equals(s)) {
                f.set(span, zh);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " translateSpan error: " + t);
        }
    }

    /** 已知前缀（带尾部空格/冒号）替换；命中则替换前缀部分，保留变量。 */
    private static String prefixMatch(String s) {
        String zh = HARDCODED.get("Phone number ");
        if (s.startsWith("Phone number ") && zh != null) {
            return zh + s.substring("Phone number ".length());
        }
        zh = HARDCODED.get("Security status: ");
        if (s.startsWith("Security status: ") && zh != null) {
            return zh + s.substring("Security status: ".length());
        }
        return null;
    }

    private static void hookTextGetter(final Class<?> clazz, final String method, final Class<?>... params) {
        try {
            // params 是完整的方法参数类型列表（如 getText -> int.class；
            // getQuantityText -> int.class, int.class），不再额外拼接。
            final XC_MethodHook hook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        int resid = ((Integer) param.args[0]).intValue();
                        CharSequence zh = translate(resid,
                                (Resources) param.thisObject);
                        if (zh != null) {
                            param.setResult(zh);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + " translate(" + method + ") error: " + t);
                    }
                }
            };
            // 有些重载（如 Resources#getText(int, Theme)）在 Android 16 上
            // 已不存在或是 @hide，findAndHookMethod 会直接抛 NoSuchMethodError。
            // hookDeep 沿父类链查找并返回布尔值，缺失时静默跳过，不中断后续 hook。
            if (!HookUtil.hookDeep(clazz, method, params, hook)) {
                XposedBridge.log(TAG + " hook skipped (method absent): "
                        + clazz.getName() + "." + method);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " hook " + clazz.getName() + "." + method + " fail: " + t);
        }
    }

    private static void loadTranslations() {
        if (zhByName != null) {
            return;
        }
        synchronized (MainHook.class) {
            if (zhByName != null) {
                return;
            }
            Map<String, String> map = new HashMap<String, String>();
            try {
                InputStream is = MainHook.class.getClassLoader().getResourceAsStream(ASSET);
                if (is == null) {
                    XposedBridge.log(TAG + " asset not found: " + ASSET);
                    return;
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                is.close();
                JSONObject obj = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
                Iterator<String> it = obj.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    String val = obj.optString(key);
                    if (val != null && val.length() > 0) {
                        map.put(key, val);
                    }
                }
                zhByName = map;
                XposedBridge.log(TAG + " loaded translations: " + map.size());
            } catch (Throwable t) {
                zhByName = map;
                XposedBridge.log(TAG + " load translations fail: " + t);
            }
            // 源码映射（en/vi 原文 -> 中文），供绕过资源路径的 setText/setHint/ZInstant 使用
            try {
                InputStream is = MainHook.class.getClassLoader().getResourceAsStream("assets/src_map.json");
                if (is != null) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                    }
                    is.close();
                    JSONObject obj = new JSONObject(new String(bos.toByteArray(), "UTF-8"));
                    Map<String, String> en = new HashMap<String, String>();
                    Map<String, String> vi = new HashMap<String, String>();
                    JSONObject enObj = obj.optJSONObject("en");
                    if (enObj != null) {
                        Iterator<String> it = enObj.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            String v = enObj.optString(k);
                            if (v != null && v.length() > 0) {
                                en.put(k, v);
                            }
                        }
                    }
                    JSONObject viObj = obj.optJSONObject("vi");
                    if (viObj != null) {
                        Iterator<String> it = viObj.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            String v = viObj.optString(k);
                            if (v != null && v.length() > 0) {
                                vi.put(k, v);
                            }
                        }
                    }
                    zhByEn = en;
                    zhByVi = vi;
                    XposedBridge.log(TAG + " loaded src map en=" + en.size() + " vi=" + vi.size());
                } else {
                    XposedBridge.log(TAG + " src_map.json not found, source-map fallback disabled");
                }
            } catch (Throwable t) {
                XposedBridge.log(TAG + " load src map fail: " + t);
            }
        }
    }

    /**
     * 按英文/越南语原文查找中文（HARDCODED 优先，再查全量源码映射）。
     *
     * 语言闸门：越南语模式下返回 null，界面保持越南语原文。
     */
    private static String lookupSource(String s) {
        if (!uiLocalize) {
            return null; // 界面汉化关了：硬编码/setText/ZInstant 文本一律不翻
        }
        if (viMode && !zhModeProven) {
            return null;
        }
        return lookupSourceInner(s);
    }

    /** 实际的文本映射实现。 */
    private static String lookupSourceInner(String s) {
        if (s == null || s.length() == 0) {
            return null;
        }
        String zh = HARDCODED.get(s);
        if (zh != null && !zh.equals(s)) {
            return zh;
        }
        if (zhByEn == null) {
            loadTranslations();
        }
        if (zhByEn != null) {
            zh = zhByEn.get(s);
            if (zh != null && !zh.equals(s)) {
                return zh;
            }
        }
        if (zhByVi != null) {
            zh = zhByVi.get(s);
            if (zh != null && !zh.equals(s)) {
                return zh;
            }
        }
        return null;
    }

    /**
     * 判断当前 Resources 的配置语言是否为越南语。
     *
     * 依据：Zalo 的「语言」设置会改写 Resources 的 Configuration（getLocales()），
     * 切到越南语时首选项语言为 "vi"；切到英文时为 "en"。
     */
    static boolean isViMode(Resources res) {
        boolean vi = false;
        if (res != null) {
            try {
                android.content.res.Configuration cfg = res.getConfiguration();
                android.os.LocaleList locales = cfg.getLocales();
                if (locales != null && !locales.isEmpty()) {
                    String lang = locales.get(0).getLanguage();
                    vi = "vi".equals(lang);
                }
            } catch (Throwable ignored) {
                vi = false;
            }
        }
        return vi;
    }

    /**
     * 根据资源 ID 返回中文翻译；无翻译或非 Zalo 资源时返回 null（保持原样）。
     *
     * 语言闸门：越南语模式下直接返回 null，界面保持越南语原文。
     */
    static String translate(int id, Resources res) {
        if (!uiLocalize) {
            return null; // 界面汉化关了：资源层一律不翻
        }
        if (id < 0x7f000000) {
            return null; // framework 资源不处理
        }
        if (res == null) {
            return null;
        }
        // 只有 Zalo 自身资源才允许更新语言标志。
        // 3.0.10：这里原来只看 id >= 0x7f000000 就更新，WebView / 系统组件也是 0x7f 资源，
        // 它们 locale 可能是 vi（越南语环境），一进来就把全局 viMode 打成 true，
        // 结果是「界面汉化还在、消息翻译整体停摆」。因此再用资源包名确认是 Zalo 自己的。
        boolean fromZalo;
        try {
            fromZalo = "com.zing.zalo".equals(res.getResourcePackageName(id));
        } catch (Throwable t) {
            fromZalo = true; // 取不到包名时按 Zalo 处理，保持旧行为
        }
        if (!fromZalo) {
            return null; // 别人的资源，不翻也不动语言标志
        }
        boolean vi = isViMode(res);
        viMode = vi;
        if (vi && !viModeLogged) {
            viModeLogged = true;
            XposedBridge.log(TAG + " vi mode detected -> translation disabled");
        }
        if (vi) {
            return null;
        }
        String zh = translateInner(id, res);
        if (zh != null) {
            zhModeProven = true;
        }
        return zh;
    }

    /** 实际的资源翻译实现。 */
    static String translateInner(int id, Resources res) {
        if (zhByName == null) {
            loadTranslations();
        }
        if (zhByName == null || zhByName.isEmpty()) {
            return null;
        }
        synchronized (zhById) {
            String zh = zhById.get(Integer.valueOf(id));
            if (zh != null) {
                return zh;
            }
            if (checkedIds.contains(Integer.valueOf(id))) {
                return null;
            }
        }
        String name;
        try {
            name = res.getResourceEntryName(id);
        } catch (Throwable t) {
            synchronized (checkedIds) {
                checkedIds.add(Integer.valueOf(id));
            }
            return null;
        }
        String zh = zhByName.get(name);
        synchronized (zhById) {
            if (zh != null) {
                zhById.put(Integer.valueOf(id), zh);
            }
            checkedIds.add(Integer.valueOf(id));
        }
        return zh;
    }
}
