package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class DisguiseTest {

  @Test
  void anAddressKeepsItsFirstLetterAndWhereItIs() {
    assertThat(Disguise.email("mira@example.com")).isEqualTo("m***@example.com");
    assertThat(Disguise.email("m@example.com")).isEqualTo("m***@example.com");
  }

  @Test
  void aLetterOfTwoHalvesStaysWhole() {
    assertThat(Disguise.email("\uD835\uDC1Aa@example.com"))
        .isEqualTo("\uD835\uDC1A***@example.com");
  }

  @Test
  void theCaseOfAnAddressDoesNotShow() {
    ContactValue mira = ContactValue.of(ContactKind.EMAIL, " Mira@Example.com ", null);
    assertThat(mira.shown()).isEqualTo("m***@example.com");
    assertThat(mira.revealed()).isEqualTo("Mira@Example.com");
  }

  @Test
  void aNumberKeepsItsLastThreeDigits() {
    assertThat(Disguise.phone("+9995550100")).isEqualTo("***100");
  }

  @Test
  void aPostalAddressKeepsTheCity() {
    assertThat(
            Disguise.address(
                new PostalAddress(List.of("Harbour Lane 7"), "20457", "Fieldport", "DE")))
        .isEqualTo("***, Fieldport, DE");
  }
}
