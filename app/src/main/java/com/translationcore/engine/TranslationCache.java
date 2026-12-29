package com.translationcore.engine;

import com.translationcore.model.TranslationResult;
import com.translationcore.port.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Generation-guarded LRU translation cache. Failed/partial results are never stored. */
public final class TranslationCache {
  public static final long TTL_NANOS = TimeUnit.MINUTES.toNanos(10);
  public static final int MAX_ENTRIES = 128;
  public static final int MAX_TOTAL_CHARS = 256000;
  public static final int MAX_ENTRY_CHARS = 32000;

  private static final class Entry {
    final TranslationResult result;
    final long storedAtNanos;

    Entry(TranslationResult result, long storedAtNanos) {
      this.result = result;
      this.storedAtNanos = storedAtNanos;
    }
  }

  private final Clock clock;
  private final Map<String, Entry> entries = new LinkedHashMap<>(32, 0.75f, true);
  private final AtomicLong generation = new AtomicLong();
  private int totalChars;

  public TranslationCache() {
    this(Clock.SYSTEM);
  }

  public TranslationCache(Clock clock) {
    this.clock = clock == null ? Clock.SYSTEM : clock;
  }

  public long currentGeneration() {
    return generation.get();
  }

  public TranslationResult get(String key) {
    synchronized (entries) {
      Entry entry = entries.get(key);
      if (entry == null) {
        return null;
      }
      if (clock.nanoTime() - entry.storedAtNanos < TTL_NANOS) {
        return new TranslationResult(entry.result.text, null, entry.result.route, true, 0L);
      }
      totalChars -= entry.result.text.length();
      entries.remove(key);
      return null;
    }
  }

  public void putIfGenerationMatches(String key, TranslationResult result, long expectedGeneration) {
    if (result == null
        || result.text == null
        || result.text.length() > MAX_ENTRY_CHARS
        || expectedGeneration != generation.get()) {
      return;
    }
    synchronized (entries) {
      if (expectedGeneration != generation.get()) {
        return;
      }
      Entry old = entries.put(key, new Entry(result, clock.nanoTime()));
      if (old != null) {
        totalChars -= old.result.text.length();
      }
      totalChars += result.text.length();
      while (entries.size() > MAX_ENTRIES || totalChars > MAX_TOTAL_CHARS) {
        String firstKey = entries.keySet().iterator().next();
        totalChars -= entries.remove(firstKey).result.text.length();
      }
    }
  }

  public void clear() {
    synchronized (entries) {
      entries.clear();
      totalChars = 0;
      generation.incrementAndGet();
    }
  }

  public int size() {
    synchronized (entries) {
      return entries.size();
    }
  }
}
