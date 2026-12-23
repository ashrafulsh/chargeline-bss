package dev.chargeline.platform.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class AuditChain {

  private static final int HASH_BYTES = 32;

  private AuditChain() {}

  public static byte[] start() {
    return new byte[HASH_BYTES];
  }

  public static byte[] next(byte[] previous, AuditEntry entry) {
    MessageDigest digest = sha256();
    digest.update(previous);
    return digest.digest(CanonicalJson.of(entry.fields()).getBytes(StandardCharsets.UTF_8));
  }

  public static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }
}
