package com.zalocn;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.util.Xml;
import java.io.File;
import java.io.FileInputStream;
import java.util.HashMap;
import java.util.Map;
import org.xmlpull.v1.XmlPullParser;

/* JADX INFO: loaded from: classes2.dex */
public class TranslateConfig {
    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";
    public static final String DEFAULT_MODEL = "gpt-4o-mini";
    static final String PREFS_FILE = "/data/data/com.zalocn/shared_prefs/zalocn_translate.xml";
    static final String PREFS_NAME = "zalocn_translate";
    static final String TAG = "[ZALO-ZH]";
    private static volatile TranslateConfig cached;
    private static volatile Object xsp;
    public static final String[][] TARGET_LANGS = {new String[]{"zh", "中文"}, new String[]{"en", "英语"}, new String[]{"th", "泰语"}, new String[]{"lo", "老挝语"}, new String[]{"km", "高棉语"}, new String[]{"my", "缅甸语"}, new String[]{"ms", "马来语"}, new String[]{"id", "印尼语"}, new String[]{"ja", "日语"}, new String[]{"ko", "韩语"}, new String[]{"vi", "越南语"}};
    private static volatile long cachedMtime = -1;
    private static volatile boolean xspTried = false;
    private static volatile boolean xspLogged = false;
    public String baseUrl = DEFAULT_BASE_URL;
    public String apiKey = "";
    public String model = DEFAULT_MODEL;
    public String engine = "ai";
    public boolean enabled = true;
    public String customPrompt = "";
    public boolean inputKeepOriginal = true;
    public String incomingTargetLang = "zh";
    public String outgoingTargetLang = "vi";
    public boolean uiLocalize = true;

    static void logSafe(String str) {
        ModLog.w("ZALO-ZH", str);
    }

    public static String targetLangName(String str) {
        if (str != null) {
            for (String[] strArr : TARGET_LANGS) {
                if (strArr[0].equals(str)) {
                    return strArr[1];
                }
            }
            return "中文";
        }
        return "中文";
    }

    static TranslateConfig copyOf(TranslateConfig translateConfig) {
        TranslateConfig translateConfig2 = new TranslateConfig();
        translateConfig2.baseUrl = translateConfig.baseUrl;
        translateConfig2.apiKey = translateConfig.apiKey;
        translateConfig2.model = translateConfig.model;
        translateConfig2.engine = translateConfig.engine;
        translateConfig2.enabled = translateConfig.enabled;
        translateConfig2.customPrompt = translateConfig.customPrompt;
        translateConfig2.inputKeepOriginal = translateConfig.inputKeepOriginal;
        translateConfig2.incomingTargetLang = translateConfig.incomingTargetLang;
        translateConfig2.outgoingTargetLang = translateConfig.outgoingTargetLang;
        translateConfig2.uiLocalize = translateConfig.uiLocalize;
        return translateConfig2;
    }

    public static TranslateConfig loadForHookFresh() {
        try {
            if (!xspTried) {
                loadForHook();
            }
            if (xsp != null) {
                xspReload(xsp);
                cached = fromXsp(xsp);
                cachedMtime = -1L;
                return cached;
            }
            return loadForHook();
        } catch (Throwable th) {
            return cached != null ? cached : new TranslateConfig();
        }
    }

    public static TranslateConfig loadForHook() {
        try {
            Map<String, String> map = HostConfigBridge.read();
            Log.i(TAG, "loadForHook: bridge keys=" + (map == null ? -1 : map.size()) + " hostCtx=" + (HostContext.get() != null));
            if (map != null && !map.isEmpty()) {
                cached = fromMap(map);
                cachedMtime = -1L;
                return cached;
            }
            if (!xspTried) {
                xspTried = true;
                try {
                    xsp = newXsp();
                } catch (Throwable th) {
                    logSafe("[ZALO-ZH] XSharedPreferences unavailable: " + th);
                    xsp = null;
                }
            }
            if (xsp != null) {
                try {
                    if (cached == null || xspHasFileChanged(xsp)) {
                        xspReload(xsp);
                        cached = fromXsp(xsp);
                        cachedMtime = -1L;
                    }
                    return cached;
                } catch (Throwable th2) {
                    if (!xspLogged) {
                        xspLogged = true;
                        logSafe("[ZALO-ZH] XSharedPreferences read fail: " + th2);
                    }
                    xsp = null;
                }
            }
            File file = new File(PREFS_FILE);
            long jLastModified = file.exists() ? file.lastModified() : -1L;
            if (cached != null && jLastModified == cachedMtime) {
                return cached;
            }
            TranslateConfig translateConfig = new TranslateConfig();
            if (file.exists()) {
                translateConfig = fromMap(readPrefsXml(file));
            }
            cached = translateConfig;
            cachedMtime = jLastModified;
            return translateConfig;
        } catch (Throwable th3) {
            logSafe("[ZALO-ZH] load config fail: " + th3);
            return cached != null ? cached : new TranslateConfig();
        }
    }

    private static TranslateConfig fromXsp(Object obj) {
        HashMap map = new HashMap();
        try {
            Object objXspGetAll = xspGetAll(obj);
            if (objXspGetAll instanceof Map) {
                for (Object item : ((Map) objXspGetAll).entrySet()) {
                    Map.Entry entry = (Map.Entry) item;
                    Object value = entry.getValue();
                    String strValueOf = String.valueOf(entry.getKey());
                    if (value instanceof String) {
                        map.put(strValueOf, (String) value);
                    } else if (value instanceof Boolean) {
                        map.put(strValueOf, ((Boolean) value).booleanValue() ? "true" : "false");
                    } else if (value instanceof Number) {
                        map.put(strValueOf, String.valueOf(value));
                    }
                }
                Log.i(TAG, "xsp read OK, keys=" + map.size() + " hasModelProfiles=" + map.containsKey("modelProfiles") + " modelProfilesLen=" + (map.get("modelProfiles") == null ? -1 : ((String) map.get("modelProfiles")).length()));
                return fromMap(map);
            }
        } catch (Throwable th) {
            logSafe("[ZALO-ZH] xsp getAll fail: " + th);
        }
        String[] strArr = {"baseUrl", "apiKey", "model", "engine", "enabled", "autoIncoming", "customPrompt", "inputKeepOriginal", "incomingTargetLang", "outgoingTargetLang", "uiLocalize"};
        for (int i = 0; i < 11; i++) {
            String str = strArr[i];
            try {
                String strXspGetString = xspGetString(obj, str, null);
                if (strXspGetString != null) {
                    map.put(str, strXspGetString);
                }
            } catch (Throwable th2) {
            }
        }
        return fromMap(map);
    }

    static Class<?> xspClass() throws Exception {
        return Class.forName("de.robv.android.xposed.XSharedPreferences");
    }

    static Object newXsp() throws Exception {
        try {
            Object objInvoke = Class.forName("android.app.AndroidAppHelper").getMethod("getSharedPreferencesForPackage", String.class, String.class, Integer.TYPE).invoke(null, "com.zalocn", PREFS_NAME, 0);
            if (objInvoke != null) {
                Log.i(TAG, "xsp via AndroidAppHelper OK");
                return objInvoke;
            }
        } catch (Throwable th) {
            Log.i(TAG, "xsp via AndroidAppHelper fail: " + th);
        }
        Class<?> clsXspClass = xspClass();
        Object objNewInstance = clsXspClass.getConstructor(String.class, String.class).newInstance("com.zalocn", PREFS_NAME);
        try {
            clsXspClass.getMethod("reload", new Class[0]).invoke(objNewInstance, new Object[0]);
        } catch (Throwable th2) {
        }
        Log.i(TAG, "xsp via XSharedPreferences OK");
        return objNewInstance;
    }

    static void xspReload(Object obj) {
        try {
            xspClass().getMethod("reload", new Class[0]).invoke(obj, new Object[0]);
        } catch (Throwable th) {
        }
    }

    static boolean xspHasFileChanged(Object obj) {
        try {
            Object objInvoke = xspClass().getMethod("hasFileChanged", new Class[0]).invoke(obj, new Object[0]);
            return (objInvoke instanceof Boolean) && ((Boolean) objInvoke).booleanValue();
        } catch (Throwable th) {
            return true;
        }
    }

    static Object xspGetAll(Object obj) {
        try {
            if (obj instanceof SharedPreferences) {
                return ((SharedPreferences) obj).getAll();
            }
            return xspClass().getMethod("getAll", new Class[0]).invoke(obj, new Object[0]);
        } catch (Throwable th) {
            return null;
        }
    }

    static String xspGetString(Object obj, String str, String str2) {
        try {
            if (obj instanceof SharedPreferences) {
                return ((SharedPreferences) obj).getString(str, str2);
            }
            Object objInvoke = xspClass().getMethod("getString", String.class, String.class).invoke(obj, str, str2);
            return objInvoke instanceof String ? (String) objInvoke : str2;
        } catch (Throwable th) {
            return str2;
        }
    }

    private static TranslateConfig fromMap(Map<String, String> map) {
        TranslateConfig translateConfig = new TranslateConfig();
        translateConfig.baseUrl = nonEmpty(map.get("baseUrl"), DEFAULT_BASE_URL);
        translateConfig.apiKey = nonEmpty(map.get("apiKey"), "");
        translateConfig.model = nonEmpty(map.get("model"), DEFAULT_MODEL);
        translateConfig.engine = nonEmpty(map.get("engine"), "ai");
        translateConfig.enabled = ("false".equals(map.get("enabled")) || "false".equals(map.get("autoIncoming"))) ? false : true;
        translateConfig.customPrompt = nonEmpty(map.get("customPrompt"), "");
        translateConfig.inputKeepOriginal = !"false".equals(map.get("inputKeepOriginal"));
        translateConfig.incomingTargetLang = nonEmpty(map.get("incomingTargetLang"), "zh");
        translateConfig.outgoingTargetLang = nonEmpty(map.get("outgoingTargetLang"), "vi");
        translateConfig.uiLocalize = !"false".equals(map.get("uiLocalize"));
        return translateConfig;
    }

    public static TranslateConfig loadForSettings(Context context) {
        TranslateConfig translateConfig = new TranslateConfig();
        try {
            SharedPreferences sharedPreferencesOpenPrefs = openPrefs(context);
            translateConfig.baseUrl = nonEmpty(sharedPreferencesOpenPrefs.getString("baseUrl", null), DEFAULT_BASE_URL);
            translateConfig.apiKey = nonEmpty(sharedPreferencesOpenPrefs.getString("apiKey", null), "");
            translateConfig.model = nonEmpty(sharedPreferencesOpenPrefs.getString("model", null), DEFAULT_MODEL);
            translateConfig.engine = nonEmpty(sharedPreferencesOpenPrefs.getString("engine", null), "ai");
            translateConfig.enabled = sharedPreferencesOpenPrefs.getBoolean("enabled", true) && sharedPreferencesOpenPrefs.getBoolean("autoIncoming", true);
            translateConfig.customPrompt = nonEmpty(sharedPreferencesOpenPrefs.getString("customPrompt", null), "");
            translateConfig.inputKeepOriginal = sharedPreferencesOpenPrefs.getBoolean("inputKeepOriginal", true);
            translateConfig.incomingTargetLang = nonEmpty(sharedPreferencesOpenPrefs.getString("incomingTargetLang", null), "zh");
            translateConfig.outgoingTargetLang = nonEmpty(sharedPreferencesOpenPrefs.getString("outgoingTargetLang", null), "vi");
            translateConfig.uiLocalize = sharedPreferencesOpenPrefs.getBoolean("uiLocalize", true);
        } catch (Throwable th) {
            logSafe("[ZALO-ZH] load settings config fail: " + th);
        }
        return translateConfig;
    }

    static SharedPreferences openPrefs(Context context) {
        try {
            return context.getSharedPreferences(PREFS_NAME, 1);
        } catch (SecurityException e) {
            logSafe("[ZALO-ZH] MODE_WORLD_READABLE not supported, fallback MODE_PRIVATE: " + e);
            return context.getSharedPreferences(PREFS_NAME, 0);
        }
    }

    public void saveForSettings(Context context) {
        try {
            SharedPreferences.Editor editorEdit = openPrefs(context).edit();
            editorEdit.putString("baseUrl", this.baseUrl);
            editorEdit.putString("apiKey", this.apiKey);
            editorEdit.putString("model", this.model);
            editorEdit.putString("engine", this.engine);
            editorEdit.putBoolean("enabled", this.enabled);
            editorEdit.remove("autoIncoming");
            editorEdit.putString("customPrompt", this.customPrompt);
            editorEdit.putBoolean("inputKeepOriginal", this.inputKeepOriginal);
            editorEdit.putString("incomingTargetLang", this.incomingTargetLang);
            editorEdit.putString("outgoingTargetLang", this.outgoingTargetLang);
            editorEdit.putBoolean("uiLocalize", this.uiLocalize);
            editorEdit.commit();
        } catch (Throwable th) {
            logSafe("[ZALO-ZH] save config fail: " + th);
        }
    }

    static Map<String, String> readPrefsXml(File file) throws Exception {
        HashMap map = new HashMap();
        FileInputStream fileInputStream = null;
        try {
            FileInputStream fileInputStream2 = new FileInputStream(file);
            try {
                XmlPullParser xmlPullParserNewPullParser = Xml.newPullParser();
                xmlPullParserNewPullParser.setInput(fileInputStream2, "UTF-8");
                String attributeValue = null;
                for (int eventType = xmlPullParserNewPullParser.getEventType(); eventType != 1; eventType = xmlPullParserNewPullParser.next()) {
                    if (eventType == 2) {
                        String name = xmlPullParserNewPullParser.getName();
                        if ("string".equals(name) || "boolean".equals(name)) {
                            attributeValue = xmlPullParserNewPullParser.getAttributeValue(null, "name");
                            if ("boolean".equals(name)) {
                                map.put(attributeValue, xmlPullParserNewPullParser.getAttributeValue(null, "value"));
                                attributeValue = null;
                            }
                        } else {
                            attributeValue = null;
                        }
                    } else {
                        if (eventType == 4) {
                            if (attributeValue != null) {
                                map.put(attributeValue, xmlPullParserNewPullParser.getText());
                                attributeValue = null;
                            }
                        }
                    }
                }
                try {
                    fileInputStream2.close();
                } catch (Throwable th) {
                }
                return map;
            } catch (Throwable th2) {
                fileInputStream = fileInputStream2;
                if (fileInputStream != null) {
                    try {
                        fileInputStream.close();
                    } catch (Throwable th3) {
                    }
                }
                throw th2;
            }
        } catch (Throwable th4) {
            return map;
        }
    }

    static String nonEmpty(String str, String str2) {
        return (str == null || str.length() == 0) ? str2 : str;
    }

    public boolean hasApi() {
        return this.baseUrl != null && this.baseUrl.length() > 0 && this.model != null && this.model.length() > 0;
    }
}
