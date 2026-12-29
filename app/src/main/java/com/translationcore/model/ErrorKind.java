package com.translationcore.model;

/** Fine-grained error taxonomy separating auth, rate limit, client, server and TLS causes. */
public enum ErrorKind {
  NONE,
  INVALID_REQUEST,
  CANCELLED,
  INTERRUPTED,
  DEADLINE,
  BUSY,
  EMPTY,
  AUTH_FAILED,
  RATE_LIMITED,
  CLIENT_ERROR,
  SERVER_ERROR,
  HTTP_ERROR,
  API_ERROR,
  TRUNCATED,
  TLS_CERTIFICATE,
  TLS_HANDSHAKE,
  TLS_HANDSHAKE_TRANSIENT,
  DNS,
  TIMEOUT,
  INVALID_ENDPOINT,
  RESPONSE_TOO_LARGE,
  CONFIG_ERROR,
  INTERNAL,
  OTHER;

  public static ErrorKind classify(String code) {
    if (code == null || code.isEmpty()) {
      return NONE;
    }
    if ("invalid_request".equals(code)) return INVALID_REQUEST;
    if ("cancelled".equals(code)) return CANCELLED;
    if ("interrupted".equals(code)) return INTERRUPTED;
    if ("deadline".equals(code)) return DEADLINE;
    if ("busy".equals(code)) return BUSY;
    if ("empty".equals(code)) return EMPTY;
    if (code.startsWith("config_")) return CONFIG_ERROR;
    if (code.startsWith("http_")) {
      try {
        int status = Integer.parseInt(code.substring(5));
        if (status == 401 || status == 403) return AUTH_FAILED;
        if (status == 429) return RATE_LIMITED;
        if (status == 408) return TIMEOUT;
        if (status >= 400 && status < 500) return CLIENT_ERROR;
        if (status >= 500 && status < 600) return SERVER_ERROR;
      } catch (NumberFormatException ignored) {
      }
      return HTTP_ERROR;
    }
    if ("api_error".equals(code)) return API_ERROR;
    if (code.contains("truncated") || code.contains("incomplete")) return TRUNCATED;
    if ("tls_certificate".equals(code)) return TLS_CERTIFICATE;
    if ("tls_handshake_transient".equals(code)) return TLS_HANDSHAKE_TRANSIENT;
    if ("tls_handshake".equals(code)) return TLS_HANDSHAKE;
    if ("dns".equals(code)) return DNS;
    if (code.contains("timeout")) return TIMEOUT;
    if ("invalid_endpoint".equals(code)) return INVALID_ENDPOINT;
    if ("response_too_large".equals(code)) return RESPONSE_TOO_LARGE;
    if ("internal".equals(code)) return INTERNAL;
    return OTHER;
  }

  public static String userMessage(String code) {
    if (code == null) return "翻译未完成";
    if ("http_401".equals(code) || "http_403".equals(code)) {
      return "API 鉴权失败：HTTP " + code.substring(5);
    }
    if ("http_429".equals(code)) return "接口限流（HTTP 429），请稍后重试";
    if (code.startsWith("http_")) return "API 错误：HTTP " + code.substring(5);
    if ("iflytek_unavailable".equals(code)) return "讯飞翻译组件未就绪，请稍后重试";
    if ("host_initializing".equals(code)) return "讯飞翻译组件正在启动，请稍后重试";
    if ("iflytek_invalid_endpoint".equals(code)) return "讯飞桥接地址无效，请检查 API 地址";
    if ("deadline".equals(code) || code.contains("timeout")) return "网络较慢，已到等待时限，请重试";
    if (code.contains("truncated") || code.contains("incomplete")) return "接口响应中断，未使用不完整译文";
    if ("tls_certificate".equals(code)) return "TLS 证书验证失败";
    if (code.contains("tls")) return "TLS 连接验证失败";
    if ("dns".equals(code)) return "DNS 解析失败";
    if ("busy".equals(code)) return "翻译请求较多，请稍后重试";
    if ("config_unreadable".equals(code)) return "配置暂时无法读取";
    if ("config_invalid".equals(code)) return "配置无效，请检查设置";
    return "翻译未完成（" + code + "）";
  }
}
