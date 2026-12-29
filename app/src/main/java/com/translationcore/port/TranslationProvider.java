package com.translationcore.port;

import com.translationcore.model.ProviderCapabilities;

/** Unified contract for translation providers executed inside the scheduler. */
public interface TranslationProvider {
  String id();

  ProviderCapabilities capabilities();

  String execute(AttemptContext attempt) throws Exception;
}
