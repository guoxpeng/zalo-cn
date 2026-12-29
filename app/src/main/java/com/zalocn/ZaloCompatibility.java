package com.zalocn;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;

/* JADX INFO: loaded from: classes2.dex */
public final class ZaloCompatibility {
    private static volatile Class<?> messageClass;
    private static volatile Field translationField;

    private ZaloCompatibility() {
    }

    public static Class<?> firstClass(ClassLoader classLoader, String[] strArr) {
        String str = "ldg";
        try {
            if (!contains(strArr, "ry3") && !contains(strArr, "vv3")) {
                if (!contains(strArr, "mdg") && !contains(strArr, "p7g")) {
                    if (!contains(strArr, "ldg") && !contains(strArr, "o7g")) {
                        if (contains(strArr, "dx3")) {
                            Class<?> clsMessageClass = messageClass(classLoader);
                            for (Method method : Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRow", false, classLoader).getDeclaredMethods()) {
                                Class<?>[] parameterTypes = method.getParameterTypes();
                                if (method.getName().equals("i2") && parameterTypes.length == 3 && parameterTypes[0] == clsMessageClass && parameterTypes[2] == Integer.TYPE) {
                                    return parameterTypes[1];
                                }
                            }
                            return null;
                        }
                        if (contains(strArr, "ow3") || contains(strArr, "xt3")) {
                            Class<?> clsMessageClass2 = messageClass(classLoader);
                            for (Method method2 : Class.forName("com.zing.zalo.ui.chat.contextmenu.MessageContextMenuView", false, classLoader).getDeclaredMethods()) {
                                Class<?>[] parameterTypes2 = method2.getParameterTypes();
                                if (method2.getName().equals("C6") && parameterTypes2.length == 4 && parameterTypes2[0] == Integer.TYPE && parameterTypes2[1] == clsMessageClass2 && parameterTypes2[3] == Boolean.TYPE) {
                                    return parameterTypes2[2];
                                }
                            }
                            return null;
                        }
                        for (String str2 : strArr) {
                            try {
                                return Class.forName(str2, false, classLoader);
                            } catch (Throwable th) {
                            }
                        }
                        return null;
                    }
                    Field fieldTranslationField = translationField(messageClass(classLoader));
                    if (fieldTranslationField == null) {
                        return null;
                    }
                    String name = fieldTranslationField.getType().getName();
                    if ("gmg".equals(name)) {
                        str = "fmg";
                    } else if (!"mdg".equals(name)) {
                        str = "p7g".equals(name) ? "o7g" : null;
                    }
                    if (str == null) {
                        return null;
                    }
                    String[] strArr2 = {str};
                    for (int i = 0; i < 1; i++) {
                        try {
                            Class<?> cls = Class.forName(strArr2[i], false, classLoader);
                            cls.getConstructor(String.class, String.class);
                            if (cls.getField("a").getType() == String.class) {
                                return cls;
                            }
                        } catch (ReflectiveOperationException e) {
                        }
                    }
                    return null;
                }
                Field fieldTranslationField2 = translationField(messageClass(classLoader));
                if (fieldTranslationField2 == null) {
                    return null;
                }
                return fieldTranslationField2.getType();
            }
            return messageClass(classLoader);
        } catch (Throwable th2) {
            return null;
        }
    }

    private static boolean contains(String[] strArr, String str) {
        for (String str2 : strArr) {
            if (str.equals(str2)) {
                return true;
            }
        }
        return false;
    }

    private static Class<?> messageClass(ClassLoader classLoader) throws Exception {
        Class<?> cls = messageClass;
        if (cls != null) {
            return cls;
        }
        Class<?> cls2 = Class.forName("com.zing.zalo.ui.chat.chatrow.ChatRow", false, classLoader);
        Class<?> returnType = cls2.getMethod("getMessage", new Class[0]).getReturnType();
        cls2.getMethod("setMessage", returnType);
        if (!returnType.getField("b").getType().getName().equals("com.zing.zalo.data.entity.chat.message.MessageId") || returnType.getField("f").getType() != String.class || returnType.getField("c").getType() != String.class) {
            throw new NoSuchFieldException("ChatRow message schema unsupported");
        }
        messageClass = returnType;
        return returnType;
    }

    private static Field translationField(Class<?> cls) {
        Field field = translationField;
        if (field != null && field.getDeclaringClass().isAssignableFrom(cls)) {
            return field;
        }
        for (Field field2 : cls.getFields()) {
            Class<?> type = field2.getType();
            try {
                type.getConstructor(String.class, String.class, Boolean.TYPE, HashMap.class);
                if (type.getField("a").getType() == String.class && type.getField("b").getType() == String.class && type.getField("c").getType() == Boolean.TYPE && HashMap.class.isAssignableFrom(type.getField("d").getType())) {
                    translationField = field2;
                    return field2;
                }
            } catch (ReflectiveOperationException e) {
            }
        }
        return null;
    }

    public static String fieldName(Object obj, String str) {
        Class<?> cls;
        Field fieldTranslationField;
        return (obj == null || !"o3".equals(str) || (cls = messageClass) == null || !cls.isInstance(obj) || (fieldTranslationField = translationField(cls)) == null) ? str : fieldTranslationField.getName();
    }
}
