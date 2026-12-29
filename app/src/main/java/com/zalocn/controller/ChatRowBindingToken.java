package com.zalocn.controller;

/** Immutable identity token guarding recycled chat rows against stale translation updates. */
public final class ChatRowBindingToken {
  public final String conversationId;
  public final String messageId;
  public final long scrollGeneration;
  public final String targetLang;
  public final int langVersion;

  public ChatRowBindingToken(
      String conversationId,
      String messageId,
      long scrollGeneration,
      String targetLang,
      int langVersion) {
    this.conversationId = conversationId == null ? "" : conversationId;
    this.messageId = messageId == null ? "" : messageId;
    this.scrollGeneration = scrollGeneration;
    this.targetLang = targetLang == null ? "" : targetLang;
    this.langVersion = langVersion;
  }

  public boolean matches(ChatRowBindingToken current) {
    return current != null
        && this.scrollGeneration == current.scrollGeneration
        && this.langVersion == current.langVersion
        && this.conversationId.equals(current.conversationId)
        && this.messageId.equals(current.messageId)
        && this.targetLang.equals(current.targetLang);
  }
}
