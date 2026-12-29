package com.zalocn;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import org.json.JSONArray;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes2.dex */
public class LlmClient {
    private static final int CONNECT_TIMEOUT_MS = 6000;
    private static final int READ_TIMEOUT_MS = 10000;
    static final String TAG = "[ZALO-ZH]";
    static String lastError = null;

    public static String translate(TranslateConfig translateConfig, String str, String str2, String str3, String str4) {
        return translateOnce(translateConfig, str, str2, str3, str4);
    }

    private static String translateOnce(TranslateConfig translateConfig, String str, String str2, String str3, String str4) {
        HttpURLConnection httpURLConnection;
        int i;
        if (translateConfig == null || str == null || str.trim().length() == 0) {
            return null;
        }
        lastError = null;
        if (translateConfig.engine != null && !"ai".equals(translateConfig.engine)) {
            String strTranslate = FreeTranslateClient.translate(translateConfig.engine, str, str2, str3);
            if (strTranslate == null) {
                lastError = "免费引擎翻译失败，请检查网络";
            }
            return strTranslate;
        }
        if (!translateConfig.hasApi()) {
            lastError = "未填 API 地址或模型";
            return null;
        }
        try {
            String strSubstring = translateConfig.baseUrl;
            while (strSubstring.endsWith("/")) {
                strSubstring = strSubstring.substring(0, strSubstring.length() - 1);
            }
            httpURLConnection = (HttpURLConnection) new URL(strSubstring + "/chat/completions").openConnection();
            try {
                httpURLConnection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                httpURLConnection.setReadTimeout(READ_TIMEOUT_MS);
                httpURLConnection.setRequestMethod("POST");
                httpURLConnection.setDoOutput(true);
                httpURLConnection.setRequestProperty("Content-Type", "application/json");
                if (translateConfig.apiKey != null && translateConfig.apiKey.length() > 0) {
                    httpURLConnection.setRequestProperty("Authorization", "Bearer " + translateConfig.apiKey);
                }
                String strTargetLangName = TranslateConfig.targetLangName(str3);
                StringBuilder sb = new StringBuilder();
                if ("auto".equals(str2)) {
                    sb.append("你是一名翻译。自动识别用户给出的消息的语言，").append("翻译成").append(strTargetLangName).append("。");
                } else {
                    sb.append("你是一名翻译。把用户给出的").append(TranslateConfig.targetLangName(str2)).append("翻译成").append(strTargetLangName).append("。");
                }
                sb.append("只输出" + strTargetLangName + "译文，绝对不要重复或输出原文，不要解释、不要加引号、").append("不要补充原文没有的内容；人名、地名、品牌名保留原文；语气保持口语自然。");
                if (translateConfig.customPrompt != null && translateConfig.customPrompt.trim().length() > 0) {
                    String strTrim = translateConfig.customPrompt.trim();
                    StringBuilder sb2 = new StringBuilder();
                    for (String str5 : strTrim.split("[。\n；;]")) {
                        if (!str5.contains("中文-越南语") && !str5.contains("保留输入的中文原文") && !str5.contains("换行输出") && !str5.contains("全局保留") && str5.trim().length() > 0) {
                            sb2.append(str5.trim()).append("。");
                        }
                    }
                    if (sb2.length() > 0) {
                        sb.append("\n另外，请遵守以下翻译要求：\n").append((CharSequence) sb2);
                    }
                }
                StringBuilder sb3 = new StringBuilder();
                if (str4 != null && str4.length() > 0) {
                    sb3.append("会话上下文（仅供消歧，不要翻译这部分）：\n").append(str4).append("\n\n");
                }
                sb3.append("待翻译：\n").append(str);
                JSONObject jSONObject = new JSONObject();
                jSONObject.put("model", translateConfig.model);
                jSONObject.put("temperature", 0.3d);
                jSONObject.put("stream", true);
                JSONArray jSONArray = new JSONArray();
                JSONObject jSONObject2 = new JSONObject();
                jSONObject2.put("role", "system");
                jSONObject2.put("content", sb.toString());
                jSONArray.put(jSONObject2);
                JSONObject jSONObject3 = new JSONObject();
                jSONObject3.put("role", "user");
                jSONObject3.put("content", sb3.toString());
                jSONArray.put(jSONObject3);
                jSONObject.put("messages", jSONArray);
                OutputStream outputStream = httpURLConnection.getOutputStream();
                outputStream.write(jSONObject.toString().getBytes("UTF-8"));
                outputStream.flush();
                outputStream.close();
                int responseCode = httpURLConnection.getResponseCode();
                InputStream errorStream = (responseCode < 200 || responseCode >= 300) ? httpURLConnection.getErrorStream() : httpURLConnection.getInputStream();
                if (responseCode >= 200 && responseCode < 300) {
                    String sseOrJson = readSseOrJson(errorStream);
                    if (sseOrJson != null && sseOrJson.trim().length() != 0) {
                        String strTrim2 = sseOrJson.trim();
                        if (httpURLConnection != null) {
                            try {
                                httpURLConnection.disconnect();
                            } catch (Throwable th4) {
                            }
                        }
                        return strTrim2;
                    }
                    lastError = "API 返回内容为空";
                    if (httpURLConnection == null) {
                        return null;
                    }
                    try {
                        httpURLConnection.disconnect();
                        return null;
                    } catch (Throwable th5) {
                        return null;
                    }
                }
                String all = readAll(errorStream);
                ModLog.w(TAG, " LLM HTTP " + responseCode + ": " + safeHead(all));
                lastError = classifyHttpError(responseCode, all, translateConfig.model);
                if (httpURLConnection == null) {
                    return null;
                }
                try {
                    httpURLConnection.disconnect();
                    return null;
                } catch (Throwable th6) {
                    return null;
                }
            } catch (Throwable th7) {
                ModLog.w(TAG, " LLM translate fail: " + th7);
                lastError = classifyNetworkError(th7);
                return null;
            } finally {
                if (httpURLConnection != null) {
                    try {
                        httpURLConnection.disconnect();
                    } catch (Throwable th3) {
                    }
                }
            }
        } catch (Throwable th8) {
            ModLog.w(TAG, " LLM translate fail: " + th8);
            lastError = classifyNetworkError(th8);
            return null;
        }
    }

    private static String classifyHttpError(int i, String str, String str2) {
        String lowerCase = str != null ? str.toLowerCase() : "";
        if (lowerCase.contains("model") && (lowerCase.contains("not found") || lowerCase.contains("does not exist") || lowerCase.contains("unknown model") || lowerCase.contains("invalid model") || lowerCase.contains("no such model"))) {
            return "找不到模型 " + str2 + "：请检查模型名称是否写对";
        }
        if (i == 404) {
            return "API 地址有误：接口返回 404，请检查 API 地址";
        }
        if (i == 401 || i == 403) {
            return "API 错误：HTTP " + i + "（密钥可能不对或无权限）";
        }
        return "API 错误：HTTP " + i + "（" + safeHead(str) + "）";
    }

    private static String classifyNetworkError(Throwable th) {
        String message = th.getMessage() != null ? th.getMessage() : "";
        if (th instanceof UnknownHostException) {
            return "API 地址有误：域名解析失败（" + message + "）";
        }
        if (th instanceof MalformedURLException) {
            return "API 地址有误：地址格式不对（" + message + "）";
        }
        if (th instanceof SocketTimeoutException) {
            return "连接失败：连接超时（" + message + "）";
        }
        if (th instanceof ConnectException) {
            return "连接失败：服务器连不上（" + message + "）";
        }
        if (th instanceof SecurityException) {
            return "连接失败：没有联网权限（" + message + "）";
        }
        if (th instanceof IOException) {
            return "连接失败：" + message;
        }
        return "网络请求失败：" + th;
    }

    private static String readAll(InputStream inputStream) throws Exception {
        if (inputStream == null) {
            return "";
        }
        BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(inputStream, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        while (true) {
            String line = bufferedReader.readLine();
            if (line != null) {
                sb.append(line).append('\n');
            } else {
                bufferedReader.close();
                return sb.toString();
            }
        }
    }

    private static String readSseOrJson(InputStream inputStream) throws Exception {
        JSONObject jSONObjectOptJSONObject;
        JSONObject jSONObjectOptJSONObject2;
        String strOptString;
        if (inputStream == null) {
            return null;
        }
        BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(inputStream, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        StringBuilder sb2 = new StringBuilder();
        boolean z = false;
        while (true) {
            String line = bufferedReader.readLine();
            if (line == null) {
                break;
            }
            sb2.append(line).append('\n');
            if (line.startsWith("data:")) {
                String strTrim = line.substring(5).trim();
                if (strTrim.length() == 0) {
                    continue;
                } else {
                    if ("[DONE]".equals(strTrim)) {
                        z = true;
                        break;
                    }
                    try {
                        JSONArray jSONArrayOptJSONArray = new JSONObject(strTrim).optJSONArray("choices");
                        if (jSONArrayOptJSONArray != null && jSONArrayOptJSONArray.length() != 0 && (jSONObjectOptJSONObject2 = jSONArrayOptJSONArray.optJSONObject(0).optJSONObject("delta")) != null && (strOptString = jSONObjectOptJSONObject2.optString("content", null)) != null) {
                            sb.append(strOptString);
                        }
                    } catch (Throwable th) {
                    }
                    z = true;
                }
            }
        }
        bufferedReader.close();
        if (!z) {
            JSONArray jSONArrayOptJSONArray2 = new JSONObject(sb2.toString()).optJSONArray("choices");
            if (jSONArrayOptJSONArray2 == null || jSONArrayOptJSONArray2.length() == 0 || (jSONObjectOptJSONObject = jSONArrayOptJSONArray2.optJSONObject(0).optJSONObject("message")) == null) {
                return null;
            }
            return jSONObjectOptJSONObject.optString("content", null);
        }
        return sb.toString();
    }

    private static String safeHead(String str) {
        if (str == null) {
            return "";
        }
        return str.length() > 200 ? str.substring(0, 200) : str;
    }
}
