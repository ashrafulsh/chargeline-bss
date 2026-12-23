package dev.chargeline.platform.core;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public final class SignedLinks {

  public record Target(UUID tenant, UUID subject) {}

  private static final int CONTENT_BYTES = 2 * 16 + 8;

  private final Signatures signatures;

  public SignedLinks(byte[] key) {
    this.signatures = new Signatures(key);
  }

  public String sign(String kind, UUID tenant, UUID subject, Instant expiry) {
    return signatures.sign(
        kind,
        ByteBuffer.allocate(CONTENT_BYTES)
            .putLong(tenant.getMostSignificantBits())
            .putLong(tenant.getLeastSignificantBits())
            .putLong(subject.getMostSignificantBits())
            .putLong(subject.getLeastSignificantBits())
            .putLong(expiry.toEpochMilli())
            .array());
  }

  public Optional<Target> read(String kind, String token, Instant now) {
    return signatures
        .read(kind, token)
        .filter(content -> content.length == CONTENT_BYTES)
        .flatMap(content -> target(ByteBuffer.wrap(content), now));
  }

  private static Optional<Target> target(ByteBuffer fields, Instant now) {
    Target target =
        new Target(
            new UUID(fields.getLong(), fields.getLong()),
            new UUID(fields.getLong(), fields.getLong()));
    return now.toEpochMilli() < fields.getLong() ? Optional.of(target) : Optional.empty();
  }
}
