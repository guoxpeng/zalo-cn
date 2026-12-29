package com.zalocn.controller;

import java.util.ArrayDeque;
import java.util.Deque;

/** Collects bounded per-conversation disambiguation context (strictly last 5 messages). */
public final class ConversationContextCollector {
  public static final int DEFAULT_MAX_MESSAGES = 5;

  private final int maxMessages;
  private final Deque<String> messages = new ArrayDeque<>();

  public ConversationContextCollector() {
    this(DEFAULT_MAX_MESSAGES);
  }

  public ConversationContextCollector(int maxMessages) {
    this.maxMessages = Math.max(0, maxMessages);
  }

  public synchronized void record(String message) {
    if (maxMessages == 0 || message == null) {
      return;
    }
    String clean = message.trim();
    if (clean.isEmpty()) {
      return;
    }
    messages.addLast(clean);
    while (messages.size() > maxMessages) {
      messages.removeFirst();
    }
  }

  public synchronized String buildPromptContext() {
    if (messages.isEmpty()) {
      return "";
    }
    StringBuilder out = new StringBuilder();
    for (String msg : messages) {
      if (out.length() > 0) {
        out.append('\n');
      }
      out.append(msg);
    }
    return out.toString();
  }

  public synchronized int size() {
    return messages.size();
  }

  public synchronized void clear() {
    messages.clear();
  }
}
