package com.translationcore.port;

/** Injectable monotonic clock source (nanoseconds). */
public interface Clock {
  Clock SYSTEM = System::nanoTime;

  long nanoTime();
}
