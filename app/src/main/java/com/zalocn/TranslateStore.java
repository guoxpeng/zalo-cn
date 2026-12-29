package com.zalocn;

import android.content.Context;
import android.content.SharedPreferences;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

/* JADX INFO: loaded from: classes2.dex */
public class TranslateStore {
    private static final int MAX_CACHE_ENTRIES = 2000;
    private static final String PREFS = "zalocn_tm";
    static final String TAG = "[ZALO-ZH]";
    private volatile Set<String> cacheKeys = null;
    private final SharedPreferences sp;

    public TranslateStore(Context context) {
        this.sp = context.getSharedPreferences(PREFS, 0);
    }

    private static String cacheKey(String str, String str2, String str3) {
        return "c2:" + str2 + ">" + str3 + ":" + sha1(str);
    }

    private synchronized void ensureCacheKeys() {
        if (this.cacheKeys != null) {
            return;
        }
        Set<String> setSynchronizedSet = Collections.synchronizedSet(new HashSet());
        try {
            for (String str : this.sp.getAll().keySet()) {
                if (str.startsWith("c:") || str.startsWith("c2:")) {
                    setSynchronizedSet.add(str);
                }
            }
        } catch (Throwable th) {
        }
        this.cacheKeys = setSynchronizedSet;
    }

    static long timestampOf(String str) {
        int iIndexOf;
        if (str == null || (iIndexOf = str.indexOf(124)) <= 0) {
            return 0L;
        }
        try {
            return Long.parseLong(str.substring(0, iIndexOf));
        } catch (Throwable th) {
            return 0L;
        }
    }

    static String stripTimestamp(String str) {
        if (str == null) {
            return null;
        }
        int iIndexOf = str.indexOf(124);
        if (iIndexOf <= 0) {
            return str;
        }
        try {
            Long.parseLong(str.substring(0, iIndexOf));
            return str.substring(iIndexOf + 1);
        } catch (Throwable th) {
            return str;
        }
    }

    public String getCached(String str, String str2, String str3) {
        if (str == null) {
            return null;
        }
        try {
            return stripTimestamp(this.sp.getString(cacheKey(str, str2, str3), null));
        } catch (Throwable th) {
            return null;
        }
    }

    public synchronized void putCached(String str, String str2, String str3, String str4) {
        if (str == null || str4 == null) {
            return;
        }
        try {
            ensureCacheKeys();
            String strCacheKey = cacheKey(str, str2, str3);
            SharedPreferences.Editor editorEdit = this.sp.edit();
            editorEdit.putString(strCacheKey, System.currentTimeMillis() + "|" + str4);
            editorEdit.apply();
            this.cacheKeys.add(strCacheKey);
            trimCache();
        } catch (Throwable th) {
            ModLog.w(TAG, " putCached fail: " + th);
        }
    }

    public synchronized void removeCached(String str, String str2, String str3) {
        if (str == null) {
            return;
        }
        try {
            ensureCacheKeys();
            String strCacheKey = cacheKey(str, str2, str3);
            SharedPreferences.Editor editorEdit = this.sp.edit();
            editorEdit.remove(strCacheKey);
            editorEdit.apply();
            this.cacheKeys.remove(strCacheKey);
        } catch (Throwable th) {
            ModLog.w(TAG, " removeCached fail: " + th);
        }
    }

    private synchronized void trimCache() {
        try {
            ensureCacheKeys();
            if (this.cacheKeys.size() <= MAX_CACHE_ENTRIES) {
                return;
            }
            ArrayList<String> arrayList = new ArrayList(this.cacheKeys);
            final HashMap map = new HashMap();
            for (String str : arrayList) {
                String string = null;
                try {
                    string = this.sp.getString(str, null);
                } catch (Throwable th) {
                }
                if (string == null) {
                    map.put(str, -1L);
                } else {
                    map.put(str, Long.valueOf(timestampOf(string)));
                }
            }
            Collections.sort(arrayList, new Comparator<String>() { // from class: com.zalocn.TranslateStore.1
                @Override // java.util.Comparator
                public int compare(String str2, String str3) {
                    long jLongValue = ((Long) map.get(str2)).longValue();
                    long jLongValue2 = ((Long) map.get(str3)).longValue();
                    if (jLongValue < jLongValue2) {
                        return -1;
                    }
                    return jLongValue > jLongValue2 ? 1 : 0;
                }
            });
            int size = arrayList.size() - MAX_CACHE_ENTRIES;
            SharedPreferences.Editor editorEdit = this.sp.edit();
            for (int i = 0; i < size; i++) {
                editorEdit.remove((String) arrayList.get(i));
                this.cacheKeys.remove(arrayList.get(i));
            }
            editorEdit.apply();
        } catch (Throwable th2) {
        }
    }

    public boolean isHidden(String str) {
        if (str == null) {
            return false;
        }
        return this.sp.getBoolean("hide:" + str, false);
    }

    public void setHidden(String str, boolean z) {
        if (str == null) {
            return;
        }
        SharedPreferences.Editor editorEdit = this.sp.edit();
        editorEdit.putBoolean("hide:" + str, z);
        editorEdit.apply();
    }

    static String sha1(String str) {
        try {
            byte[] bArrDigest = MessageDigest.getInstance("SHA-1").digest(str.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : bArrDigest) {
                sb.append(String.format("%02x", Integer.valueOf(b & 255)));
            }
            return sb.toString();
        } catch (Throwable th) {
            return Integer.toHexString(str.hashCode());
        }
    }
}
