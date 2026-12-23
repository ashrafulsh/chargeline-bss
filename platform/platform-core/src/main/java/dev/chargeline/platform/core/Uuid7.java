package dev.chargeline.platform.core;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

public final class Uuid7 {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final long MAX_MILLIS = (1L << 48) - 1;
  private static final long VERSION = 7L << 12;
  private static final long RANDOM_BITS_BESIDE_VERSION = 0xFFFL;
  private static final long RFC_VARIANT = 0b10L << 62;
  private static final long RANDOM_BITS_BESIDE_VARIANT = ~(0b11L << 62);

  private Uuid7() {}

  public static UUID at(Instant instant) {
    long millis = instant.toEpochMilli();
    if (millis < 0 || millis > MAX_MILLIS) {
      throw new IllegalArgumentException("moment does not fit in 48 bits: " + instant);
    }
    long high = millis << 16 | VERSION | RANDOM.nextLong() & RANDOM_BITS_BESIDE_VERSION;
    long low = RFC_VARIANT | RANDOM.nextLong() & RANDOM_BITS_BESIDE_VARIANT;
    return new UUID(high, low);
  }
}
