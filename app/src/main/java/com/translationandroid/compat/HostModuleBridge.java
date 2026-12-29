package com.translationandroid.compat;

import com.translationcore.port.AttemptContext;

/** Minimal host-specific bridge implemented by each module's thin legacy adapter. */
public interface HostModuleBridge {
  String languageName(String code);

  void writeLastError(String userMessage);

  String callFreeEngine(String engine, String text, String from, String to, AttemptContext attempt)
      throws Exception;
}
