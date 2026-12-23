package dev.chargeline.platform.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class Signatures {

  private static final String ALGORITHM = "HmacSHA256";
  private static final int MAC_BYTES = 32;

  private final SecretKeySpec key;

  public Signatures(byte[] key) {
    if (key.length < MAC_BYTES) {
      throw new IllegalArgumentException("a signing key needs 32 bytes or more");
    }
    this.key = new SecretKeySpec(key, ALGORITHM);
  }

  public String sign(String kind, byte[] content) {
    byte[] signed = Arrays.copyOf(content, content.length + MAC_BYTES);
    System.arraycopy(mac(kind, content), 0, signed, content.length, MAC_BYTES);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(signed);
  }

  public Optional<byte[]> read(String kind, String token) {
    byte[] signed;
    try {
      signed = Base64.getUrlDecoder().decode(token);
    } catch (IllegalArgumentException notEncoded) {
      return Optional.empty();
    }
    if (signed.length < MAC_BYTES) {
      return Optional.empty();
    }
    byte[] content = Arrays.copyOf(signed, signed.length - MAC_BYTES);
    byte[] signature = Arrays.copyOfRange(signed, content.length, signed.length);
    return MessageDigest.isEqual(signature, mac(kind, content))
        ? Optional.of(content)
        : Optional.empty();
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
