package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static dev.chargeline.platform.web.IdempotencyIT.refused;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class TextWithoutAPlaceIT extends RulesTest {

  @Test
  void aTextTheDatabaseCannotHoldIsTheFaultOfTheCaller() {
    refused(post(fresh(), label("a\\u0000b")), 400, "text-invalid");
  }

  @Test
  void suchATextIsRefusedInASearchToo() {
    refused(
        call(
            HttpMethod.GET,
            "/rules?prefix=a\0b",
            administrator(LARKFIELD, SOMEBODY),
            "",
            headers -> {}),
        400,
        "text-invalid");
  }

  @Test
  void aValueThatIsTooLongStaysAFaultOfTheService() {
    assertThat(post(fresh(), label("x".repeat(81))).getStatus().value()).isEqualTo(500);
  }
}
