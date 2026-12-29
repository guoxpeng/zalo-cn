package com.translationandroid.http;

import com.translationcore.port.AttemptFailure;
import java.io.IOException;
import java.io.Reader;

/**
 * Character-bounded reader preventing unbounded single-line allocation (OOM) from hostile or
 * malformed HTTP/SSE streams.
 */
public final class BoundedReader {
  private BoundedReader() {}

  /**
   * Reads a single CR/LF/CRLF terminated line up to maxChars.
   * Throws AttemptFailure("response_too_large", true) immediately if the limit is exceeded.
   */
  public static String readBoundedLine(Reader reader, int maxChars)
      throws IOException, AttemptFailure {
    if (maxChars < 0) {
      throw new AttemptFailure("response_too_large", true);
    }
    int first = reader.read();
    if (first == -1) {
      return null;
    }
    StringBuilder line = new StringBuilder();
    int ch = first;
    while (ch != -1) {
      if (ch == '\n') {
        break;
      }
      if (ch == '\r') {
        reader.mark(1);
        int next = reader.read();
        if (next != '\n' && next != -1) {
          reader.reset();
        }
        break;
      }
      if (line.length() >= maxChars) {
        throw new AttemptFailure("response_too_large", true);
      }
      line.append((char) ch);
      ch = reader.read();
    }
    return line.toString();
  }

  /** Reads an entire response body up to maxChars, failing immediately on overflow. */
  public static String readBoundedText(Reader reader, int maxChars)
      throws IOException, AttemptFailure {
    if (reader == null) {
      return "";
    }
    StringBuilder out = new StringBuilder();
    char[] buf = new char[4096];
    int n;
    while ((n = reader.read(buf)) >= 0) {
      if (out.length() + n > maxChars) {
        throw new AttemptFailure("response_too_large", true);
      }
      out.append(buf, 0, n);
    }
    return out.toString();
  }
}
