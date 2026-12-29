package com.zalocn;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes2.dex */
public class ModelProfile {
    static final String TAG = "ZALO-ZH";
    public String apiKey;
    public String baseUrl;
    public boolean builtin;
    public String engine;
    public String model;
    public String name;

    public ModelProfile() {
        this.engine = "ai";
    }

    public ModelProfile(String str, String str2, String str3, String str4, boolean z) {
        this(str, str2, str3, str4, "ai", z);
    }

    public ModelProfile(String str, String str2, String str3, String str4, String str5, boolean z) {
        this.engine = "ai";
        this.name = str;
        this.baseUrl = str2;
        this.apiKey = str3;
        this.model = str4;
        this.engine = str5;
        this.builtin = z;
    }

    public static List<ModelProfile> defaults() {
        ArrayList arrayList = new ArrayList();
        arrayList.add(new ModelProfile("Google 翻译（免密钥，推荐）", "", "", "", "google", true));
        arrayList.add(new ModelProfile("Google 翻译·备用通道（免密钥）", "", "", "", "google2", true));
        arrayList.add(new ModelProfile("Bing 翻译（免密钥）", "", "", "", "bing", true));
        arrayList.add(new ModelProfile("MyMemory 翻译记忆库（免密钥）", "", "", "", "mymemory", true));
        arrayList.add(new ModelProfile("讯飞翻译（内置桥接）", "127.0.0.1:18765", "", "", "iflytek", true));
        arrayList.add(new ModelProfile("bilibili 免密钥翻译", "https://index-translate.bilibili.com/v1", "", "Index-Translate-35B-A3B", "ai", true));
        arrayList.add(new ModelProfile("OpenAI", TranslateConfig.DEFAULT_BASE_URL, "", TranslateConfig.DEFAULT_MODEL, "ai", true));
        arrayList.add(new ModelProfile("DeepSeek", "https://api.deepseek.com/v1", "", "deepseek-chat", "ai", true));
        return arrayList;
    }

    public static List<ModelProfile> load(Context context) {
        ArrayList arrayList = new ArrayList();
        try {
            String rawFromPrefs = readRawFromPrefs(context);
            if (rawFromPrefs != null && rawFromPrefs.length() != 0) {
                JSONArray jSONArray = new JSONArray(rawFromPrefs);
                for (int i = 0; i < jSONArray.length(); i++) {
                    JSONObject jSONObjectOptJSONObject = jSONArray.optJSONObject(i);
                    if (jSONObjectOptJSONObject != null) {
                        ModelProfile modelProfile = new ModelProfile();
                        modelProfile.name = jSONObjectOptJSONObject.optString("name", "");
                        modelProfile.baseUrl = jSONObjectOptJSONObject.optString("baseUrl", "");
                        modelProfile.apiKey = jSONObjectOptJSONObject.optString("apiKey", "");
                        modelProfile.model = jSONObjectOptJSONObject.optString("model", "");
                        modelProfile.engine = jSONObjectOptJSONObject.optString("engine", "ai");
                        modelProfile.builtin = jSONObjectOptJSONObject.optBoolean("builtin", false);
                        if (modelProfile.name.length() > 0) {
                            arrayList.add(modelProfile);
                        } else {
                            continue;
                        }
                    }
                }
                // 老配置只含旧版 profile，补齐新增的内置免密钥引擎（含讯飞内置桥接）
                List<ModelProfile> defs = defaults();
                boolean added = false;
                for (int d = 0; d < defs.size(); d++) {
                    ModelProfile dp = defs.get(d);
                    if (!"iflytek".equals(dp.engine) && !"google".equals(dp.engine)
                            && !"google2".equals(dp.engine) && !"bing".equals(dp.engine)
                            && !"mymemory".equals(dp.engine)) {
                        continue;
                    }
                    boolean exists = false;
                    for (int k = 0; k < arrayList.size(); k++) {
                        if (dp.engine.equals(((ModelProfile) arrayList.get(k)).engine)) {
                            exists = true;
                            break;
                        }
                    }
                    if (!exists) {
                        arrayList.add(dp);
                        added = true;
                    }
                }
                for (int k = 0; k < arrayList.size(); k++) {
                    ModelProfile mp = (ModelProfile) arrayList.get(k);
                    if ("iflytek".equals(mp.engine) && mp.builtin
                            && (mp.baseUrl == null || mp.baseUrl.trim().length() == 0)) {
                        mp.baseUrl = "127.0.0.1:18765";
                        added = true;
                    }
                }
                if (added) {
                    save(context, arrayList);
                }
                return arrayList;
            }
            return arrayList;
        } catch (Throwable th) {
            ModLog.w(TAG, " load profiles fail: " + th);
            return arrayList;
        }
    }

    public static String readRawFromPrefs(Context context) {
        if (context == null) {
            return null;
        }
        try {
            return TranslateConfig.openPrefs(context).getString("modelProfiles", null);
        } catch (Throwable th) {
            ModLog.w(TAG, " read raw profiles fail: " + th);
            return null;
        }
    }

    public static void save(Context context, List<ModelProfile> list) {
        try {
            JSONArray jSONArray = new JSONArray();
            for (ModelProfile modelProfile : list) {
                JSONObject jSONObject = new JSONObject();
                jSONObject.put("name", modelProfile.name);
                jSONObject.put("baseUrl", modelProfile.baseUrl);
                jSONObject.put("apiKey", modelProfile.apiKey);
                jSONObject.put("model", modelProfile.model);
                jSONObject.put("engine", modelProfile.engine);
                jSONObject.put("builtin", modelProfile.builtin);
                jSONArray.put(jSONObject);
            }
            TranslateConfig.openPrefs(context).edit().putString("modelProfiles", jSONArray.toString()).commit();
        } catch (Throwable th) {
            ModLog.w(TAG, " save profiles fail: " + th);
        }
    }

    public static String loadActiveName(Context context) {
        try {
            return TranslateConfig.openPrefs(context).getString("activeProfile", null);
        } catch (Throwable th) {
            return null;
        }
    }

    public static void saveActiveName(Context context, String str) {
        try {
            TranslateConfig.openPrefs(context).edit().putString("activeProfile", str).commit();
        } catch (Throwable th) {
            ModLog.w(TAG, " save active profile fail: " + th);
        }
    }

    public static int indexOfName(List<ModelProfile> list, String str) {
        if (list == null || str == null) {
            return -1;
        }
        for (int i = 0; i < list.size(); i++) {
            if (str.equals(list.get(i).name)) {
                return i;
            }
        }
        return -1;
    }

    public static int indexOfValue(List<ModelProfile> list, String str, String str2) {
        if (list == null || str == null || str2 == null) {
            return -1;
        }
        for (int i = 0; i < list.size(); i++) {
            ModelProfile modelProfile = list.get(i);
            if (str.equals(modelProfile.baseUrl) && str2.equals(modelProfile.model)) {
                return i;
            }
        }
        return -1;
    }
}
