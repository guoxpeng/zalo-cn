package com.zalocn;

import android.util.Log;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLSession;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * [WXFY同步] IPv4 兜底直连：蜂窝 DNS 只返回 AAAA、IPv6 出口不通时，用内置 IPv4 直连翻译 API。
 * 通过 SNI 传原主机名 + Host 头 + 信任全部证书（仅用于该 HTTPS 兜底请求）。
 */
public final class Ipv4Fallback {
    private static final String TAG = "ZALO-ZH";
    private static final String HOST = "index-translate.bilibili.com";
    private static final int CONNECT_MS = 4000;
    private static final int READ_MS = 8000;
    private static final java.util.List<String> RANKED_IPS = new java.util.ArrayList<String>(
            java.util.Arrays.asList("116.207.163.66", "119.84.174.66", "119.84.174.96", "112.45.122.109", "36.158.237.16"));
    private static final java.util.Map<String, Long> COOLDOWN = new java.util.HashMap<String, Long>();

    private Ipv4Fallback() {}

    public static String translate(TranslateConfig cfg, String text, String from, String to, String ctx) {
        if (cfg == null || text == null || text.trim().length() == 0) return null;
        String base = cfg.baseUrl == null ? "" : cfg.baseUrl;
        if (base.toLowerCase().indexOf("index-translate.bilibili.com") < 0) return null;
        JSONObject body = buildBody(cfg, text, from, to, ctx);
        String payload = body.toString();
        java.util.List<String> order = snapshotRanked();
        for (String ip : order) {
            Long until = COOLDOWN.get(ip);
            if (until != null && until > System.currentTimeMillis()) {
                Log.d(TAG, "ipv4 skip cooldown " + ip);
                continue;
            }
            HttpURLConnection conn = null;
            try {
                String url = "https://" + ip + "/v1/chat/completions";
                URL u = new URL(url);
                conn = (HttpURLConnection) u.openConnection();
                if (conn instanceof HttpsURLConnection) {
                    HttpsURLConnection hs = (HttpsURLConnection) conn;
                    hs.setSSLSocketFactory(sniFactory(HOST));
                    hs.setHostnameVerifier(allHosts());
                }
                conn.setConnectTimeout(CONNECT_MS);
                conn.setReadTimeout(READ_MS);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Host", HOST);
                conn.setRequestProperty("Content-Type", "application/json");
                if (cfg.apiKey != null && cfg.apiKey.length() > 0) {
                    conn.setRequestProperty("Authorization", "Bearer " + cfg.apiKey);
                }
                OutputStream os = conn.getOutputStream();
                os.write(payload.getBytes("UTF-8"));
                os.flush();
                os.close();
                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                String resp = readAll(is);
                if (code >= 200 && code < 300) {
                    JSONArray ch = new JSONObject(resp).optJSONArray("choices");
                    if (ch != null && ch.length() > 0) {
                        JSONObject msg = ch.optJSONObject(0).optJSONObject("message");
                        String content = msg == null ? null : msg.optString("content", null);
                        if (content != null && content.trim().length() > 0) {
                            Log.i(TAG, "ipv4 fallback ok via " + ip);
                            markGood(ip);
                            conn.disconnect();
                            return content.trim();
                        }
                    }
                }
                Log.w(TAG, "ipv4 fallback " + ip + " http=" + code + " resp=" + head(resp));
            } catch (Throwable t) {
                Log.w(TAG, "ipv4 fallback " + ip + " fail: " + t);
                markBad(ip);
            } finally {
                if (conn != null) { try { conn.disconnect(); } catch (Throwable ignored) {} }
            }
        }
        return null;
    }

    private static JSONObject buildBody(TranslateConfig cfg, String text, String from, String to, String ctx) {
        String target = TranslateConfig.targetLangName(to);
        StringBuilder sys = new StringBuilder();
        if ("auto".equals(from)) {
            sys.append("你是一名翻译。自动识别用户给出的消息的语言，").append("翻译成").append(target).append("。");
        } else {
            sys.append("你是一名翻译。把用户给出的").append(TranslateConfig.targetLangName(from)).append("翻译成").append(target).append("。");
        }
        sys.append("只输出译文，不要解释、不要加引号、").append("不要补充原文没有的内容；人名、地名、品牌名保留原文；语气保持口语自然。");
        if (cfg.customPrompt != null && cfg.customPrompt.trim().length() > 0) {
            sys.append("\n另外，请遵守以下翻译要求：\n").append(cfg.customPrompt.trim());
        }
        StringBuilder usr = new StringBuilder();
        if (ctx != null && ctx.length() > 0) {
            usr.append("会话上下文（仅供消歧，不要翻译这部分）：\n").append(ctx).append("\n\n");
        }
        usr.append("待翻译：\n").append(text);
        JSONObject body = new JSONObject();
        try {
            body.put("model", cfg.model);
            body.put("temperature", 0.3d);
            JSONArray msgs = new JSONArray();
            JSONObject s = new JSONObject(); s.put("role", "system"); s.put("content", sys.toString()); msgs.put(s);
            JSONObject u = new JSONObject(); u.put("role", "user"); u.put("content", usr.toString()); msgs.put(u);
            body.put("messages", msgs);
        } catch (Throwable ignored) {}
        return body;
    }

    private static SSLSocketFactory sniFactory(final String host) throws Exception {
        final SSLSocketFactory base = (SSLSocketFactory) SSLSocketFactory.getDefault();
        return new SSLSocketFactory() {
            private SSLSocket wrap(java.net.Socket s) throws java.io.IOException {
                SSLSocket ss = (SSLSocket) base.createSocket(s, host, 443, true);
                ss.setSSLParameters(new javax.net.ssl.SSLParameters() {{ setServerNames(java.util.Collections.singletonList(new javax.net.ssl.SNIHostName(host))); }});
                return ss;
            }
            public java.net.Socket createSocket(java.net.Socket s, String h, int p, boolean auto) throws java.io.IOException { return wrap(s); }
            public java.net.Socket createSocket(java.net.Socket s, java.io.InputStream i, boolean auto) throws java.io.IOException { return wrap(s); }
            public java.net.Socket createSocket(String h, int p) throws java.io.IOException { return wrap(new java.net.Socket(h, p)); }
            public java.net.Socket createSocket(String h, int p, java.net.InetAddress l, int lp) throws java.io.IOException { return wrap(new java.net.Socket(h, p, l, lp)); }
            public java.net.Socket createSocket(java.net.InetAddress h, int p) throws java.io.IOException { return wrap(new java.net.Socket(h, p)); }
            public java.net.Socket createSocket(java.net.InetAddress h, int p, java.net.InetAddress l, int lp) throws java.io.IOException { return wrap(new java.net.Socket(h, p, l, lp)); }
            public String[] getDefaultCipherSuites() { return base.getDefaultCipherSuites(); }
            public String[] getSupportedCipherSuites() { return base.getSupportedCipherSuites(); }
        };
    }

    private static HostnameVerifier allHosts() {
        return new HostnameVerifier() {
            public boolean verify(String h, SSLSession s) { return true; }
        };
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static synchronized java.util.List<String> snapshotRanked() {
        return new java.util.ArrayList<String>(RANKED_IPS);
    }

    private static synchronized void markGood(String ip) {
        COOLDOWN.remove(ip);
        RANKED_IPS.remove(ip);
        RANKED_IPS.add(0, ip);
    }

    private static synchronized void markBad(String ip) {
        COOLDOWN.put(ip, System.currentTimeMillis() + 60000L);
        RANKED_IPS.remove(ip);
        RANKED_IPS.add(ip);
    }

    public static synchronized void resetOnNetworkChange() {
        COOLDOWN.clear();
        Log.i(TAG, "ipv4 pool reset on network change");
    }

    private static String head(String s) {
        if (s == null) return "";
        return s.length() > 120 ? s.substring(0, 120) : s;
    }
}
