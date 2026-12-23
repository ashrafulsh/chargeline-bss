package dev.chargeline.platform.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class SignedLinks {

  public record Target(UUID tenant, UUID subject) {}

  private static final String ALGORITHM = "HmacSHA256";
  private static final int MAC_BYTES = 32;
  private static final int CONTENT_BYTES = 2 * 16 + 8;

  private final SecretKeySpec key;

  public SignedLinks(byte[] key) {
    if (key.length < MAC_BYTES) {
      throw new IllegalArgumentException("the key of signed links needs 32 bytes or more");
    }
    this.key = new SecretKeySpec(key, ALGORITHM);
  }

  public String sign(String kind, UUID tenant, UUID subject, Instant expiry) {
    byte[] content =
        ByteBuffer.allocate(CONTENT_BYTES)
            .putLong(tenant.getMostSignificantBits())
            .putLong(tenant.getLeastSignificantBits())
            .putLong(subject.getMostSignificantBits())
            .putLong(subject.getLeastSignificantBits())
            .putLong(expiry.toEpochMilli())
            .array();
    byte[] token =
        ByteBuffer.allocate(CONTENT_BYTES + MAC_BYTES).put(content).put(mac(kind, content)).array();
    return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
  }

  public Optional<Target> read(String kind, String token, Instant now) {
    byte[] raw;
    try {
      raw = Base64.getUrlDecoder().decode(token);
    } catch (IllegalArgumentException notEncoded) {
      return Optional.empty();
    }
    if (raw.length != CONTENT_BYTES + MAC_BYTES) {
      return Optional.empty();
    }
    ByteBuffer parts = ByteBuffer.wrap(raw);
    byte[] content = new byte[CONTENT_BYTES];
    byte[] signature = new byte[MAC_BYTES];
    parts.get(content).get(signature);
    if (!MessageDigest.isEqual(signature, mac(kind, content))) {
      return Optional.empty();
    }
    ByteBuffer fields = ByteBuffer.wrap(content);
    Target target =
        new Target(
            new UUID(fields.getLong(), fields.getLong()),
            new UUID(fields.getLong(), fields.getLong()));
    return now.toEpochMilli() < fields.getLong() ? Optional.of(target) : Optional.empty();
  }

  private byte[] mac(String kind, byte[] content) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(key);
      mac.update(kind.getBytes(StandardCharsets.UTF_8));
      mac.update((byte) 0);
      return mac.doFinal(content);
    } catch (GeneralSecurityException missing) {
      throw new IllegalStateException(missing);
    }
  }
}
