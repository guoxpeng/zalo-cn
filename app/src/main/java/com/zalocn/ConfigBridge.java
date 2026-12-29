package com.zalocn;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

/* JADX INFO: loaded from: classes2.dex */
public class ConfigBridge extends ContentProvider {
    public static final String AUTHORITY = "com.zalocn.zalocncfg";
    private static final String HOST_PKG = "com.zing.zalo";
    private static final String PREFS_FILE = "/data/misc/%s/prefs/com.zalocn/zalocn_translate.xml";
    private static final String TAG = "ZALO-ZH";

    @Override // android.content.ContentProvider
    public boolean onCreate() {
        return true;
    }

    private boolean trustedCaller() {
        int callingUid = Binder.getCallingUid();
        if (callingUid == Process.myUid() || callingUid == 0 || callingUid == 1000) {
            return true;
        }
        try {
            String[] packagesForUid = getContext().getPackageManager().getPackagesForUid(callingUid);
            if (packagesForUid != null) {
                for (String str : packagesForUid) {
                    if (HOST_PKG.equals(str)) {
                        return true;
                    }
                }
            }
        } catch (Throwable th) {
            Log.w(TAG, "bridge uid lookup fail: " + th);
        }
        Log.w(TAG, "bridge reject uid=" + callingUid);
        return false;
    }

    @Override // android.content.ContentProvider
    public Bundle call(String str, String str2, Bundle bundle) {
        String byKey;
        String rawFromPrefs;
        Bundle bundle2 = new Bundle();
        boolean z = false;
        bundle2.putBoolean("ok", false);
        if (!trustedCaller()) {
            return bundle2;
        }
        try {
            Context context = getContext();
            if ("getConfig".equals(str)) {
                TranslateConfig translateConfigLoadForSettings = TranslateConfig.loadForSettings(context);
                if (translateConfigLoadForSettings == null) {
                    translateConfigLoadForSettings = new TranslateConfig();
                }
                bundle2.putString("baseUrl", translateConfigLoadForSettings.baseUrl);
                bundle2.putString("apiKey", translateConfigLoadForSettings.apiKey);
                bundle2.putString("model", translateConfigLoadForSettings.model);
                bundle2.putString("engine", translateConfigLoadForSettings.engine);
                String str3 = "true";
                bundle2.putString("enabled", translateConfigLoadForSettings.enabled ? "true" : "false");
                bundle2.putString("customPrompt", translateConfigLoadForSettings.customPrompt);
                bundle2.putString("inputKeepOriginal", translateConfigLoadForSettings.inputKeepOriginal ? "true" : "false");
                bundle2.putString("incomingTargetLang", translateConfigLoadForSettings.incomingTargetLang);
                bundle2.putString("outgoingTargetLang", translateConfigLoadForSettings.outgoingTargetLang);
                bundle2.putString("uiLocalize", translateConfigLoadForSettings.uiLocalize ? "true" : "false");
                if (!MessageArchive.isEnabled(context)) {
                    str3 = "false";
                }
                bundle2.putString("recallOriginal", str3);
                try {
                    rawFromPrefs = ModelProfile.readRawFromPrefs(context);
                } catch (Throwable th) {
                    rawFromPrefs = null;
                }
                bundle2.putString("modelProfiles", rawFromPrefs);
                z = true;
            } else if ("getProfiles".equals(str)) {
                String rawFromPrefs2 = ModelProfile.readRawFromPrefs(context);
                bundle2.putString("modelProfiles", rawFromPrefs2);
                z = rawFromPrefs2 != null;
            } else if ("getOriginal".equals(str)) {
                if (str2 != null && str2.length() > 0 && (byKey = MessageArchive.readByKey(context, str2)) != null && byKey.length() > 0) {
                    bundle2.putString("content", byKey);
                    z = true;
                }
            } else if ("ping".equals(str)) {
                z = true;
            }
        } catch (Throwable th2) {
            Log.e(TAG, "bridge call fail: " + th2);
        }
        bundle2.putBoolean("ok", z);
        return bundle2;
    }

    @Override // android.content.ContentProvider
    public Cursor query(Uri uri, String[] strArr, String str, String[] strArr2, String str2) {
        return null;
    }

    @Override // android.content.ContentProvider
    public String getType(Uri uri) {
        return null;
    }

    @Override // android.content.ContentProvider
    public Uri insert(Uri uri, ContentValues contentValues) {
        return null;
    }

    @Override // android.content.ContentProvider
    public int delete(Uri uri, String str, String[] strArr) {
        return 0;
    }

    @Override // android.content.ContentProvider
    public int update(Uri uri, ContentValues contentValues, String str, String[] strArr) {
        return 0;
    }
}
