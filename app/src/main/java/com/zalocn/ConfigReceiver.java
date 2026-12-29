package com.zalocn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import com.translationandroid.ipc.SecureConfigIpc;

/* JADX INFO: loaded from: classes2.dex */
public class ConfigReceiver extends BroadcastReceiver {
    public static final String ACTION_GET_CONFIG = "com.zalocn.GET_CONFIG";
    private static final String HOST_PKG = "com.zing.zalo";
    private static final String TAG = "ZALO-ZH";
    private Context ctx;

    @Override // android.content.BroadcastReceiver
    public void onReceive(Context context, Intent intent) {
        try {
            this.ctx = context;
            if (intent == null || !ACTION_GET_CONFIG.equals(intent.getAction())) {
                return;
            }
            if (!trusted()) {
                Log.w(TAG, "receiver reject(get): untrusted sender");
                return;
            }
            setResultCode(-1);
            setResultExtras(configBundle(context));
            Log.i(TAG, "receiver getConfig");
        } catch (Throwable th) {
            Log.e(TAG, " receiver fail: " + th);
        }
    }

    static Bundle configBundle(Context context) {
        Bundle bundle = new Bundle();
        try {
            TranslateConfig translateConfigLoadForSettings = TranslateConfig.loadForSettings(context);
            if (translateConfigLoadForSettings == null) {
                translateConfigLoadForSettings = new TranslateConfig();
            }
            bundle.putBoolean("ok", true);
            bundle.putString("baseUrl", translateConfigLoadForSettings.baseUrl);
            bundle.putString("apiKey", translateConfigLoadForSettings.apiKey);
            bundle.putString("model", translateConfigLoadForSettings.model);
            bundle.putString("engine", translateConfigLoadForSettings.engine);
            String str = "true";
            bundle.putString("enabled", translateConfigLoadForSettings.enabled ? "true" : "false");
            bundle.putString("customPrompt", translateConfigLoadForSettings.customPrompt);
            bundle.putString("inputKeepOriginal", translateConfigLoadForSettings.inputKeepOriginal ? "true" : "false");
            bundle.putString("incomingTargetLang", translateConfigLoadForSettings.incomingTargetLang);
            bundle.putString("outgoingTargetLang", translateConfigLoadForSettings.outgoingTargetLang);
            if (!translateConfigLoadForSettings.uiLocalize) {
                str = "false";
            }
            bundle.putString("uiLocalize", str);
            bundle.putString("recallOriginal", MessageArchive.isEnabled(context) ? "true" : "false");
            bundle.putString("modelProfiles", ModelProfile.readRawFromPrefs(context));
        } catch (Throwable th) {
            Log.e(TAG, " configBundle fail: " + th);
            bundle.putBoolean("ok", false);
        }
        return bundle;
    }

    private boolean trusted() {
        return SecureConfigIpc.isTrustedBroadcastSender(this, this.ctx, HOST_PKG);
    }
}
