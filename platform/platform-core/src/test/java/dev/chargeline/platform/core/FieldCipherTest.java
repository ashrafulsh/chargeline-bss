package dev.chargeline.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.core.FieldCipher.Place;
import dev.chargeline.platform.core.FieldCipher.Unreadable;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FieldCipherTest {

  private static final String EMAIL = "mira@example.com";
  private static final Place HERE =
      new Place(UUID.randomUUID(), "contact_point", "value_enc", UUID.randomUUID());

  private final byte[] first = key();
  private final FieldCipher cipher = new FieldCipher(1, Map.of(1, first));

  @Test
  void aValueComesBackAsItWas() {
    for (String text : new String[] {EMAIL, "", "Straße 7, 東京 🙂", "x".repeat(4000)}) {
      assertThat(cipher.open(HERE, cipher.seal(HERE, text))).isEqualTo(text);
    }
  }

  @Test
  void theStoredBytesDoNotShowTheValue() {
    assertThat(new String(cipher.seal(HERE, EMAIL), StandardCharsets.ISO_8859_1))
        .doesNotContain("mira", "example");
  }

  @Test
  void twoSealsOfOneValueDiffer() {
    assertThat(cipher.seal(HERE, EMAIL)).isNotEqualTo(cipher.seal(HERE, EMAIL));
  }

  @Test
  void oneChangedByteAnywhereIsNoticed() {
    byte[] sealed = cipher.seal(HERE, EMAIL);
    for (int at = 0; at < sealed.length; at++) {
      byte[] changed = sealed.clone();
      changed[at] ^= 1;
      unreadable(cipher, HERE, changed);
    }
    unreadable(cipher, HERE, new byte[0]);
    unreadable(cipher, HERE, new byte[] {0, 0, 0, 1, 7});
  }

  @Test
  void aValueReadsOnlyInItsOwnPlace() {
    byte[] sealed = cipher.seal(HERE, EMAIL);
    unreadable(
        cipher, new Place(UUID.randomUUID(), HERE.table(), HERE.column(), HERE.row()), sealed);
    unreadable(cipher, new Place(HERE.tenant(), "customer", HERE.column(), HERE.row()), sealed);
    unreadable(cipher, new Place(HERE.tenant(), HERE.table(), "token", HERE.row()), sealed);
    unreadable(
        cipher, new Place(HERE.tenant(), HERE.table(), HERE.column(), UUID.randomUUID()), sealed);
  }

  @Test
  void anOlderKeyStillReadsAndTheNewestWrites() {
    byte[] old = cipher.seal(HERE, EMAIL);
    byte[] second = key();
    FieldCipher both = new FieldCipher(2, Map.of(1, first, 2, second));

    assertThat(both.open(HERE, old)).isEqualTo(EMAIL);
    byte[] renewed = both.seal(HERE, EMAIL);
    assertThat(new FieldCipher(2, Map.of(2, second)).open(HERE, renewed)).isEqualTo(EMAIL);
    unreadable(cipher, HERE, renewed);
  }

  @Test
  void aKeyHasExactly256Bits() {
    assertThatThrownBy(() -> new FieldCipher(1, Map.of(1, new byte[16])))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new FieldCipher(2, Map.of(1, first)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static void unreadable(FieldCipher cipher, Place place, byte[] sealed) {
    assertThatThrownBy(() -> cipher.open(place, sealed)).isInstanceOf(Unreadable.class);
  }

  private static byte[] key() {
    byte[] key = new byte[32];
    new SecureRandom().nextBytes(key);
    return key;
  }
}
