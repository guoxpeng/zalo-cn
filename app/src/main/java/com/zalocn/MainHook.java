package com.zalocn;

import android.app.Application;
import android.content.Context;
import android.content.res.Resources;
import android.os.LocaleList;
import android.widget.TextView;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes2.dex */
public class MainHook implements IXposedHookLoadPackage {
    static final String ASSET = "assets/translations.json";
    static final String PKG = "com.zing.zalo";
    static final String TAG = "[ZALO-ZH]";
    private static final Set<Integer> checkedIds;
    static volatile boolean uiLocalize;
    static volatile boolean viModeLogged;
    private static volatile Map<String, String> zhByEn;
    private static final Map<Integer, String> zhById;
    private static volatile Map<String, String> zhByName;
    private static volatile Map<String, String> zhByVi;
    static volatile boolean viMode = true;
    static volatile boolean zhModeProven = false;
    private static final Map<String, String> HARDCODED = new HashMap();

    static {
        HARDCODED.put("zBusiness", "企业工具");
        HARDCODED.put("zCloud", "云端存储");
        HARDCODED.put("My Documents", "我的文档");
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
        HARDCODED.put("Status", "状态");
        HARDCODED.put("History", "历史");
        HARDCODED.put("Security status: Strong", "安全状态：强");
        HARDCODED.put("Security status:", "安全状态：");
        HARDCODED.put("Strong", "强");
        HARDCODED.put("No security issues", "没有安全问题");
        HARDCODED.put("Other logged in devices", "其他已登录设备");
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
        HARDCODED.put("On", "已开启");
        HARDCODED.put("Verified", "已验证");
        HARDCODED.put("Zalo will require extra verification when your account is logged in on unknown devices.", "当您的账户在新设备上登录时，Zalo 将要求额外验证。");
        HARDCODED.put("You will get priority support for account-related issues", "您将获得账户相关问题的优先支持");
        HARDCODED.put("Phone number ", "手机号 ");
        HARDCODED.put("Security status: ", "安全状态：");
        HARDCODED.put("Personal Information", "个人信息");
        HARDCODED.put("Zalo name", "Zalo 名称");
        HARDCODED.put("Birthday", "生日");
        HARDCODED.put("Gender", "性别");
        HARDCODED.put("Male", "男");
        HARDCODED.put("Edit", "编辑");
        zhById = new HashMap();
        checkedIds = new HashSet();
        uiLocalize = true;
    }

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam loadPackageParam) throws Throwable {
        try {
            initHook(loadPackageParam);
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] initHook failed (isolated): " + th);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void onHostContextReady() {
        try {
            refreshConfigFromBridge();
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] refresh config from bridge fail: " + th);
        }
    }

    private void refreshConfigFromBridge() {
        try {
            new Thread(new Runnable() { // from class: com.zalocn.MainHook.1
                @Override // java.lang.Runnable
                public void run() {
                    String str;
                    for (int i = 0; i < 20; i++) {
                        try {
                            Thread.sleep(500L);
                            if (HostContext.get() != null && HostConfigBridge.read() != null) {
                                boolean z = TranslateConfig.loadForHook().uiLocalize;
                                if (z != MainHook.uiLocalize) {
                                    MainHook.uiLocalize = z;
                                }
                                Map<String, String> map = HostConfigBridge.read();
                                if (map != null && (str = map.get("recallOriginal")) != null) {
                                    RecallOriginal.setEnabled("true".equals(str));
                                }
                                XposedBridge.log("[ZALO-ZH] config refreshed from bridge, uiLocalize=" + MainHook.uiLocalize);
                                return;
                            }
                        } catch (Throwable th) {
                            XposedBridge.log("[ZALO-ZH] config refresh retry fail: " + th);
                            return;
                        }
                    }
                    XposedBridge.log("[ZALO-ZH] config refresh give up after 20 tries");
                }
            }).start();
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] start refresh thread fail: " + th);
        }
    }

    private void initHook(XC_LoadPackage.LoadPackageParam loadPackageParam) throws Throwable {
        if (!PKG.equals(loadPackageParam.packageName)) {
            return;
        }
        try {
            Object obj = loadPackageParam.getClass().getField("appContext").get(loadPackageParam);
            if (obj instanceof Context) {
                HostContext.set((Context) obj);
            }
        } catch (Throwable th) {
        }
        try {
            if (!HookUtil.hookDeep(Application.class, "attachBaseContext", new Class[]{Context.class}, new XC_MethodHook() { // from class: com.zalocn.MainHook.2
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        Object obj2 = methodHookParam.thisObject;
                        if (obj2 instanceof Context) {
                            HostContext.set((Context) obj2);
                            MainHook.this.onHostContextReady();
                        }
                    } catch (Throwable th2) {
                    }
                }
            })) {
                XposedBridge.log("[ZALO-ZH] attachBaseContext not found (non-fatal)");
            }
        } catch (Throwable th2) {
            XposedBridge.log("[ZALO-ZH] attachBaseContext hook fail: " + th2);
        }
        try {
            HookUtil.hookDeep(Application.class, "onCreate", new Class[0], new XC_MethodHook() { // from class: com.zalocn.MainHook.3
                protected void afterHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        Object obj2 = methodHookParam.thisObject;
                        if (obj2 instanceof Context) {
                            HostContext.set((Context) obj2);
                            MainHook.this.onHostContextReady();
                        }
                    } catch (Throwable th3) {
                    }
                }
            });
        } catch (Throwable th3) {
            XposedBridge.log("[ZALO-ZH] Application.onCreate hook fail: " + th3);
        }
        loadTranslations();
        try {
            uiLocalize = TranslateConfig.loadForHook().uiLocalize;
            XposedBridge.log("[ZALO-ZH] uiLocalize=" + uiLocalize);
        } catch (Throwable th4) {
            XposedBridge.log("[ZALO-ZH] uiLocalize config read fail, default true: " + th4);
        }
        refreshConfigFromBridge();
        hookTextGetter(Resources.class, "getText", Integer.TYPE);
        hookTextGetter(Resources.class, "getQuantityText", Integer.TYPE, Integer.TYPE);
        hookTextGetter(Resources.class, "getText", Integer.TYPE, Resources.Theme.class);
        hookTextGetter(Resources.class, "getString", Integer.TYPE);
        MessageHook.install(loadPackageParam);
        try {
            Class<?> cls = Class.forName("android.content.res.XResources");
            hookTextGetter(cls, "getText", Integer.TYPE);
            hookTextGetter(cls, "getText", Integer.TYPE, CharSequence.class);
            hookTextGetter(cls, "getQuantityText", Integer.TYPE, Integer.TYPE);
            XposedBridge.log("[ZALO-ZH] XResources hooks installed");
        } catch (Throwable th5) {
            XposedBridge.log("[ZALO-ZH] XResources not present, base Resources hooks only: " + th5);
        }
        try {
            XposedHelpers.findAndHookMethod(TextView.class, "setText", new Object[]{CharSequence.class, new XC_MethodHook() { // from class: com.zalocn.MainHook.4
                protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        Object obj2 = methodHookParam.args[0];
                        if (obj2 != null) {
                            String string = obj2.toString();
                            String strLookupSource = MainHook.lookupSource(string);
                            if (strLookupSource != null && !strLookupSource.equals(string)) {
                                methodHookParam.args[0] = strLookupSource;
                            }
                        }
                    } catch (Throwable th6) {
                        XposedBridge.log("[ZALO-ZH] setText hook error: " + th6);
                    }
                }
            }});
            XposedHelpers.findAndHookMethod(TextView.class, "setText", new Object[]{CharSequence.class, TextView.BufferType.class, new XC_MethodHook() { // from class: com.zalocn.MainHook.5
                protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        Object obj2 = methodHookParam.args[0];
                        if (obj2 != null) {
                            String string = obj2.toString();
                            String strLookupSource = MainHook.lookupSource(string);
                            if (strLookupSource != null && !strLookupSource.equals(string)) {
                                methodHookParam.args[0] = strLookupSource;
                            }
                        }
                    } catch (Throwable th6) {
                        XposedBridge.log("[ZALO-ZH] setText2 hook error: " + th6);
                    }
                }
            }});
            XposedHelpers.findAndHookMethod(TextView.class, "setHint", new Object[]{CharSequence.class, new XC_MethodHook() { // from class: com.zalocn.MainHook.6
                protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        Object obj2 = methodHookParam.args[0];
                        if (obj2 != null) {
                            String string = obj2.toString();
                            String strLookupSource = MainHook.lookupSource(string);
                            if (strLookupSource != null && !strLookupSource.equals(string)) {
                                methodHookParam.args[0] = strLookupSource;
                            }
                        }
                    } catch (Throwable th6) {
                        XposedBridge.log("[ZALO-ZH] setHint hook error: " + th6);
                    }
                }
            }});
            XposedBridge.log("[ZALO-ZH] TextView.setText/setHint hook installed");
        } catch (Throwable th6) {
            XposedBridge.log("[ZALO-ZH] TextView.setText hook fail: " + th6);
        }
        hookZinstantText(loadPackageParam);
        XposedBridge.log("[ZALO-ZH] module loaded, translations: " + (zhByName == null ? -1 : zhByName.size()));
    }

    private static void hookZinstantText(XC_LoadPackage.LoadPackageParam loadPackageParam) {
        String[][] strArr = {new String[]{"com.zing.zalo.zinstant.zom.node.ZOMText", "mParagraph"}, new String[]{"com.zing.zalo.zinstant.zom.node.ZOMText2", "mSpans"}};
        for (int i = 0; i < 2; i++) {
            String[] strArr2 = strArr[i];
            String str = strArr2[0];
            final String str2 = strArr2[1];
            try {
                final Class<?> cls = Class.forName(str, false, loadPackageParam.classLoader);
                XposedHelpers.findAndHookMethod(cls, "prepareTextLayout", new Object[]{Float.TYPE, Integer.TYPE, Float.TYPE, Integer.TYPE, new XC_MethodHook() { // from class: com.zalocn.MainHook.7
                    protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                        try {
                            Object[] objArr = (Object[]) MainHook.getFieldValue(methodHookParam.thisObject, str2);
                            if (objArr != null) {
                                for (Object obj : objArr) {
                                    if (obj != null) {
                                        MainHook.translateSpan(obj);
                                    }
                                }
                            }
                        } catch (Throwable th) {
                            XposedBridge.log("[ZALO-ZH] zinstant " + cls.getSimpleName() + " error: " + th);
                        }
                    }
                }});
                XposedBridge.log("[ZALO-ZH] ZInstant hook installed: " + cls.getSimpleName());
            } catch (Throwable th) {
                XposedBridge.log("[ZALO-ZH] ZInstant hook fail " + str + ": " + th);
            }
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static Object getFieldValue(Object obj, String str) throws Exception {
        Field declaredField = obj.getClass().getDeclaredField(str);
        declaredField.setAccessible(true);
        return declaredField.get(obj);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void translateSpan(Object obj) {
        try {
            Field declaredField = obj.getClass().getDeclaredField("text");
            declaredField.setAccessible(true);
            Object obj2 = declaredField.get(obj);
            if (obj2 == null) {
                return;
            }
            String string = obj2.toString();
            String strLookupSource = lookupSource(string);
            if (strLookupSource == null) {
                strLookupSource = prefixMatch(string);
            }
            if (strLookupSource != null && !strLookupSource.equals(string)) {
                declaredField.set(obj, strLookupSource);
            }
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] translateSpan error: " + th);
        }
    }

    private static String prefixMatch(String str) {
        String str2 = HARDCODED.get("Phone number ");
        if (str.startsWith("Phone number ") && str2 != null) {
            return str2 + str.substring("Phone number ".length());
        }
        String str3 = HARDCODED.get("Security status: ");
        if (str.startsWith("Security status: ") && str3 != null) {
            return str3 + str.substring("Security status: ".length());
        }
        return null;
    }

    private static void hookTextGetter(Class<?> cls, final String str, Class<?>... clsArr) {
        try {
            if (!HookUtil.hookDeep(cls, str, clsArr, new XC_MethodHook() { // from class: com.zalocn.MainHook.8
                protected void beforeHookedMethod(XC_MethodHook.MethodHookParam methodHookParam) {
                    try {
                        String strTranslate = MainHook.translate(((Integer) methodHookParam.args[0]).intValue(), (Resources) methodHookParam.thisObject);
                        if (strTranslate != null) {
                            methodHookParam.setResult(strTranslate);
                        }
                    } catch (Throwable th) {
                        XposedBridge.log("[ZALO-ZH] translate(" + str + ") error: " + th);
                    }
                }
            })) {
                XposedBridge.log("[ZALO-ZH] hook skipped (method absent): " + cls.getName() + "." + str);
            }
        } catch (Throwable th) {
            XposedBridge.log("[ZALO-ZH] hook " + cls.getName() + "." + str + " fail: " + th);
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
            HashMap map = new HashMap();
            try {
                InputStream resourceAsStream = MainHook.class.getClassLoader().getResourceAsStream(ASSET);
                if (resourceAsStream == null) {
                    XposedBridge.log("[ZALO-ZH] asset not found: assets/translations.json");
                    return;
                }
                ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
                byte[] bArr = new byte[16384];
                while (true) {
                    int i = resourceAsStream.read(bArr);
                    if (i <= 0) {
                        break;
                    } else {
                        byteArrayOutputStream.write(bArr, 0, i);
                    }
                }
                resourceAsStream.close();
                JSONObject jSONObject = new JSONObject(new String(byteArrayOutputStream.toByteArray(), "UTF-8"));
                Iterator<String> itKeys = jSONObject.keys();
                while (itKeys.hasNext()) {
                    String next = itKeys.next();
                    String strOptString = jSONObject.optString(next);
                    if (strOptString != null && strOptString.length() > 0) {
                        map.put(next, strOptString);
                    }
                }
                zhByName = map;
                XposedBridge.log("[ZALO-ZH] loaded translations: " + map.size());
                try {
                    InputStream resourceAsStream2 = MainHook.class.getClassLoader().getResourceAsStream("assets/src_map.json");
                    if (resourceAsStream2 != null) {
                        ByteArrayOutputStream byteArrayOutputStream2 = new ByteArrayOutputStream();
                        byte[] bArr2 = new byte[16384];
                        while (true) {
                            int i2 = resourceAsStream2.read(bArr2);
                            if (i2 <= 0) {
                                break;
                            } else {
                                byteArrayOutputStream2.write(bArr2, 0, i2);
                            }
                        }
                        resourceAsStream2.close();
                        JSONObject jSONObject2 = new JSONObject(new String(byteArrayOutputStream2.toByteArray(), "UTF-8"));
                        HashMap map2 = new HashMap();
                        HashMap map3 = new HashMap();
                        JSONObject jSONObjectOptJSONObject = jSONObject2.optJSONObject("en");
                        if (jSONObjectOptJSONObject != null) {
                            Iterator<String> itKeys2 = jSONObjectOptJSONObject.keys();
                            while (itKeys2.hasNext()) {
                                String next2 = itKeys2.next();
                                String strOptString2 = jSONObjectOptJSONObject.optString(next2);
                                if (strOptString2 != null && strOptString2.length() > 0) {
                                    map2.put(next2, strOptString2);
                                }
                            }
                        }
                        JSONObject jSONObjectOptJSONObject2 = jSONObject2.optJSONObject("vi");
                        if (jSONObjectOptJSONObject2 != null) {
                            Iterator<String> itKeys3 = jSONObjectOptJSONObject2.keys();
                            while (itKeys3.hasNext()) {
                                String next3 = itKeys3.next();
                                String strOptString3 = jSONObjectOptJSONObject2.optString(next3);
                                if (strOptString3 != null && strOptString3.length() > 0) {
                                    map3.put(next3, strOptString3);
                                }
                            }
                        }
                        zhByEn = map2;
                        zhByVi = map3;
                        XposedBridge.log("[ZALO-ZH] loaded src map en=" + map2.size() + " vi=" + map3.size());
                    } else {
                        XposedBridge.log("[ZALO-ZH] src_map.json not found, source-map fallback disabled");
                    }
                } catch (Throwable th) {
                    XposedBridge.log("[ZALO-ZH] load src map fail: " + th);
                }
            } catch (Throwable th2) {
                zhByName = map;
                XposedBridge.log("[ZALO-ZH] load translations fail: " + th2);
            }
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static String lookupSource(String str) {
        if (!uiLocalize) {
            return null;
        }
        if (!viMode || zhModeProven) {
            return lookupSourceInner(str);
        }
        return null;
    }

    private static String lookupSourceInner(String str) {
        String str2;
        String str3;
        if (str == null || str.length() == 0) {
            return null;
        }
        String str4 = HARDCODED.get(str);
        if (str4 != null && !str4.equals(str)) {
            return str4;
        }
        if (zhByEn == null) {
            loadTranslations();
        }
        if (zhByEn != null && (str3 = zhByEn.get(str)) != null && !str3.equals(str)) {
            return str3;
        }
        if (zhByVi == null || (str2 = zhByVi.get(str)) == null || str2.equals(str)) {
            return null;
        }
        return str2;
    }

    static boolean isViMode(Resources resources) {
        if (resources == null) {
            return false;
        }
        try {
            LocaleList locales = resources.getConfiguration().getLocales();
            if (locales == null || locales.isEmpty()) {
                return false;
            }
            return "vi".equals(locales.get(0).getLanguage());
        } catch (Throwable th) {
            return false;
        }
    }

    static String translate(int i, Resources resources) {
        boolean zEquals;
        if (!uiLocalize || i < 2130706432 || resources == null) {
            return null;
        }
        try {
            zEquals = PKG.equals(resources.getResourcePackageName(i));
        } catch (Throwable th) {
            zEquals = true;
        }
        if (!zEquals) {
            return null;
        }
        boolean zIsViMode = isViMode(resources);
        viMode = zIsViMode;
        if (zIsViMode && !viModeLogged) {
            viModeLogged = true;
            XposedBridge.log("[ZALO-ZH] vi mode detected -> translation disabled");
        }
        if (zIsViMode) {
            return null;
        }
        String strTranslateInner = translateInner(i, resources);
        if (strTranslateInner != null) {
            zhModeProven = true;
        }
        return strTranslateInner;
    }

    static String translateInner(int i, Resources resources) {
        if (zhByName == null) {
            loadTranslations();
        }
        if (zhByName == null || zhByName.isEmpty()) {
            return null;
        }
        synchronized (zhById) {
            String str = zhById.get(Integer.valueOf(i));
            if (str != null) {
                return str;
            }
            if (checkedIds.contains(Integer.valueOf(i))) {
                return null;
            }
            try {
                String str2 = zhByName.get(resources.getResourceEntryName(i));
                synchronized (zhById) {
                    if (str2 != null) {
                        zhById.put(Integer.valueOf(i), str2);
                        checkedIds.add(Integer.valueOf(i));
                    } else {
                        checkedIds.add(Integer.valueOf(i));
                    }
                }
                return str2;
            } catch (Throwable th) {
                synchronized (checkedIds) {
                    checkedIds.add(Integer.valueOf(i));
                    return null;
                }
            }
        }
    }
}
