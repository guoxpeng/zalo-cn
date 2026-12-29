package com.translationcore.engine;

/** Strips echoed source text prefix when a provider repeats the input before the translation. */
public final class EchoStripper {
  private EchoStripper() {}

  public static String strip(String answer, String original) {
    if (answer == null || original == null) {
      return answer;
    }
    String value = answer.trim();
    String source = original.trim();
    if (source.length() < 4 || !value.startsWith(source) || value.length() == source.length()) {
      return value;
    }
    char next = value.charAt(source.length());
    if (next != '\n' && next != '\r' && next != ':' && next != '：') {
      return value;
    }
    String rest = value.substring(source.length()).replaceFirst("^[\\s:：]+", "").trim();
    return rest.isEmpty() ? value : rest;
  }
}
