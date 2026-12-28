package dev.chargeline.mediation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.chargeline.mediation.domain.FileRefused;
import dev.chargeline.mediation.domain.FileRefused.Reason;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonLinesTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "null",
        "[]",
        "3",
        "{",
        "{}",
        "{\"line\":\"X\"}",
        "{\"line\":\"T\",\"records\":2,\"units\":3,\"more\":1}",
        "{\"line\":\"T\",\"records\":2,\"records\":3,\"units\":3}",
        "{\"line\":\"T\",\"records\":2,\"units\":3.5}",
        "{\"line\":\"T\",\"records\":{},\"units\":3}",
        "{\"line\":\"T\",\"records\":2,\"units\":3} {}",
        "{\"line\":\"R\",\"recordId\":\"a\\u0000b\"}",
        "{\"line\":\"R\",\"recordId\":\"a\\nb\"}",
        "{\"line\":\"R\",\"recordId\":\"a\\ud800b\"}"
      })
  void aLineThatIsNotOneKnownObjectIsRefused(String text) {
    FileRefused refused = catchThrowableOfType(FileRefused.class, () -> JsonLines.parsed(text, 7));

    assertThat(refused.reason()).isEqualTo(Reason.FILE_LINE_INVALID);
    assertThat(refused.line()).isEqualTo(7);
  }
}
