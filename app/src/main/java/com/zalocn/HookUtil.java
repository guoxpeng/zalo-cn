package com.zalocn;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.util.Arrays;

/* JADX INFO: loaded from: classes2.dex */
final class HookUtil {
    private static final String TAG = "[ZALO-ZH] ";

    private HookUtil() {
    }

    static boolean hookDeep(Class<?> cls, String str, Class<?>[] clsArr, XC_MethodHook xC_MethodHook) {
        if (cls == null) {
            return false;
        }
        for (Class<?> superclass = cls; superclass != null; superclass = superclass.getSuperclass()) {
            try {
                Method declaredMethod = superclass.getDeclaredMethod(str, clsArr);
                if (declaredMethod != null) {
                    try {
                        XposedBridge.hookMethod(declaredMethod, xC_MethodHook);
                        return true;
                    } catch (Throwable th) {
                        XposedBridge.log("[ZALO-ZH] hookMethod failed " + superclass.getName() + "." + str + " modifiers=0x" + Integer.toHexString(declaredMethod.getModifiers()) + " cl=" + superclass.getClassLoader() + " err=" + th);
                        try {
                            Object[] objArr = new Object[clsArr.length + 1];
                            System.arraycopy(clsArr, 0, objArr, 0, clsArr.length);
                            objArr[clsArr.length] = xC_MethodHook;
                            XposedHelpers.findAndHookMethod(superclass, str, objArr);
                            XposedBridge.log("[ZALO-ZH] findAndHookMethod fallback OK " + superclass.getName() + "." + str);
                            return true;
                        } catch (Throwable th2) {
                            XposedBridge.log("[ZALO-ZH] findAndHookMethod fallback failed " + superclass.getName() + "." + str + ": " + th2);
                            return false;
                        }
                    }
                }
            } catch (NoSuchMethodException e) {
            } catch (Throwable th3) {
                XposedBridge.log("[ZALO-ZH] getDeclaredMethod error " + superclass.getName() + "." + str + ": " + th3);
            }
        }
        XposedBridge.log("[ZALO-ZH] method really absent: " + cls.getName() + "." + str + " params=" + Arrays.toString(clsArr));
        return false;
    }
}
