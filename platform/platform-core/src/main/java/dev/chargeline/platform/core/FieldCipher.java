package dev.chargeline.platform.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class FieldCipher {

  public record Place(UUID tenant, String table, String column, UUID row) {

    private byte[] bytes() {
      return String.join("|", tenant.toString(), table, column, row.toString())
          .getBytes(StandardCharsets.UTF_8);
    }
  }

  public static final class Unreadable extends RuntimeException {

    private Unreadable(String why) {
      super(why);
    }
  }

  public static final int KEY_BYTES = 32;

  private static final String ALGORITHM = "AES/GCM/NoPadding";
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BYTES = 16;
  private static final int SMALLEST = Integer.BYTES + NONCE_BYTES + TAG_BYTES;

  private final int newest;
  private final Map<Integer, SecretKeySpec> keys;
  private final SecureRandom random = new SecureRandom();

  public FieldCipher(int newest, Map<Integer, byte[]> keys) {
    if (!keys.containsKey(newest)
        || keys.values().stream().anyMatch(key -> key.length != KEY_BYTES)) {
      throw new IllegalArgumentException("a data key has 32 bytes, and the newest one is needed");
    }
    this.newest = newest;
    this.keys =
        keys.entrySet().stream()
            .collect(
                Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, key -> new SecretKeySpec(key.getValue(), "AES")));
  }

  public byte[] seal(Place place, String text) {
    return seal(place, text.getBytes(StandardCharsets.UTF_8));
  }

  public String open(Place place, byte[] sealed) {
    return new String(openBytes(place, sealed), StandardCharsets.UTF_8);
  }

  public byte[] seal(Place place, byte[] content) {
    byte[] nonce = new byte[NONCE_BYTES];
    random.nextBytes(nonce);
    try {
      byte[] hidden = cipher(Cipher.ENCRYPT_MODE, newest, nonce, place).doFinal(content);
      return ByteBuffer.allocate(Integer.BYTES + NONCE_BYTES + hidden.length)
          .putInt(newest)
          .put(nonce)
          .put(hidden)
          .array();
    } catch (GeneralSecurityException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  public byte[] openBytes(Place place, byte[] sealed) {
    if (sealed.length < SMALLEST) {
      throw new Unreadable("the stored value is too short");
    }
    ByteBuffer parts = ByteBuffer.wrap(sealed);
    int version = parts.getInt();
    if (!keys.containsKey(version)) {
      throw new Unreadable("there is no key of version " + version);
    }
    byte[] nonce = new byte[NONCE_BYTES];
    parts.get(nonce);
    try {
      return cipher(Cipher.DECRYPT_MODE, version, nonce, place)
          .doFinal(sealed, parts.position(), parts.remaining());
    } catch (GeneralSecurityException changedOrMoved) {
      throw new Unreadable("the stored value was changed or belongs elsewhere");
    }
  }

  private Cipher cipher(int mode, int version, byte[] nonce, Place place)
      throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance(ALGORITHM);
    cipher.init(mode, keys.get(version), new GCMParameterSpec(TAG_BYTES * Byte.SIZE, nonce));
    cipher.updateAAD(place.bytes());
    return cipher;
  }
}
