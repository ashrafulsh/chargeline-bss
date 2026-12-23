package dev.chargeline.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SignaturesTest {

  private static final byte[] CONTENT = "users after 25".getBytes(StandardCharsets.UTF_8);

  private final Signatures signatures = new Signatures(new byte[32]);

  @Test
  void whatWasSignedIsReadBack() {
    assertThat(signatures.read("cursor", signatures.sign("cursor", CONTENT))).contains(CONTENT);
  }

  @Test
  void oneChangedBitAnywhereIsNoticed() {
    byte[] signed = Base64.getUrlDecoder().decode(signatures.sign("cursor", CONTENT));
    for (int bit = 0; bit < signed.length * 8; bit++) {
      byte[] changed = signed.clone();
      changed[bit / 8] ^= (byte) (1 << bit % 8);
      String token = Base64.getUrlEncoder().withoutPadding().encodeToString(changed);
      assertThat(signatures.read("cursor", token)).as("bit %d", bit).isEmpty();
    }
  }

  @Test
  void anotherKindOrAnotherKeyIsNotAccepted() {
    String token = signatures.sign("cursor", CONTENT);
    byte[] other = new byte[32];
    other[0] = 1;
    assertThat(signatures.read("link", token)).isEmpty();
    assertThat(new Signatures(other).read("cursor", token)).isEmpty();
  }

  @Test
  void textThatIsNoSignatureIsNotAccepted() {
    assertThat(signatures.read("cursor", "")).isEmpty();
    assertThat(signatures.read("cursor", "%%%")).isEmpty();
    assertThat(signatures.read("cursor", "QUFB")).isEmpty();
  }

  @Test
  void aShortKeyIsRefused() {
    assertThatThrownBy(() -> new Signatures(new byte[31]))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
