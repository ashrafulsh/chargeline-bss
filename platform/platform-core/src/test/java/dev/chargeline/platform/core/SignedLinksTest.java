package dev.chargeline.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SignedLinksTest {

  private static final UUID TENANT = UUID.fromString("0197a000-0000-7000-8000-00000000000a");
  private static final UUID OTHER = UUID.fromString("0197a000-0000-7000-8000-00000000000b");
  private static final UUID PAYMENT = UUID.fromString("0197a000-0000-7000-8000-0000000000c1");
  private static final Instant NOW = Instant.parse("2027-03-01T10:00:00Z");
  private static final Instant LATER = NOW.plusSeconds(60);

  private final SignedLinks links = new SignedLinks(key("one key of thirty two bytes, okay"));

  @Test
  void aLinkGivesBackItsTenantAndSubject() {
    String token = links.sign("payment", TENANT, PAYMENT, LATER);

    assertThat(links.read("payment", token, NOW)).contains(new SignedLinks.Target(TENANT, PAYMENT));
    assertThat(token).matches("[A-Za-z0-9_-]+");
  }

  @Test
  void aLinkEndsAtItsExpiry() {
    String token = links.sign("payment", TENANT, PAYMENT, LATER);

    assertThat(links.read("payment", token, LATER.minusMillis(1))).isPresent();
    assertThat(links.read("payment", token, LATER)).isEmpty();
  }

  @Test
  void oneKindIsNotAcceptedAsAnother() {
    String token = links.sign("payment", TENANT, PAYMENT, LATER);

    assertThat(links.read("callback", token, NOW)).isEmpty();
  }

  @Test
  void anotherTenantInsideTheLinkIsRefused() {
    byte[] raw = Base64.getUrlDecoder().decode(links.sign("payment", TENANT, PAYMENT, LATER));
    ByteBuffer.wrap(raw)
        .putLong(OTHER.getMostSignificantBits())
        .putLong(OTHER.getLeastSignificantBits());

    String changed = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    assertThat(links.read("payment", changed, NOW)).isEmpty();
  }

  @Test
  void aLinkOfAnotherKeyIsRefused() {
    String token =
        new SignedLinks(key("another key of thirty two bytes!!"))
            .sign("payment", TENANT, PAYMENT, LATER);

    assertThat(links.read("payment", token, NOW)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "x", "not base64 at all!", "AAAA", "é"})
  void rubbishIsRefused(String token) {
    assertThat(links.read("payment", token, NOW)).isEmpty();
  }

  @Test
  void aShortKeyIsNotTaken() {
    byte[] weak = new byte[31];
    assertThatThrownBy(() -> new SignedLinks(weak)).isInstanceOf(IllegalArgumentException.class);
  }

  private static byte[] key(String text) {
    return text.getBytes(StandardCharsets.US_ASCII);
  }
}
