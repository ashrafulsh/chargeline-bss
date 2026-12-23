package dev.chargeline.rating;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RatingGroupTest {

  @ParameterizedTest
  @CsvSource({
    "10,HOME_DATA",
    "20,ROAMING_DATA",
    "30,VOICE",
    "40,SMS",
    "50,FIXED_DATA",
    "90,ZERO_RATED"
  })
  void findsTheGroupOfACode(int code, RatingGroup expected) {
    assertThat(RatingGroup.ofCode(code)).isEqualTo(expected);
    assertThat(expected.code()).isEqualTo(code);
  }

  @Test
  void refusesAnUnknownCode() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> RatingGroup.ofCode(11))
        .withMessage("unknown rating group 11");
  }
}
