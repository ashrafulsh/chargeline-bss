package dev.chargeline.mediation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.chargeline.mediation.domain.FileCheck.Contents;
import dev.chargeline.mediation.domain.FileRefused;
import dev.chargeline.mediation.domain.FileRefused.Reason;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TrailerTest {

  private static final String EXAMPLE =
      """
      H|clg-csv-1|LK-PGW-01|000042|2027-01-16T09:00:00Z
      R|rec-000001|SUPI|imsi-001010000000001|10|2027-01-16T08:00:00Z|600|1048576|4194304||00101|ch-77001|1|F
      R|rec-000002|MSISDN|+9995550100|30|2027-01-16T08:05:00Z|125|||125|00101|ch-77002|1|F
      T|2|5243005
      """;
  private static final Contents WHOLE = new Contents(42, Instant.parse("2027-01-16T09:00:00Z"), 2);

  @Test
  void theExampleOfThePlanIsWhole() throws Exception {
    assertThat(ReadFile.csv(EXAMPLE)).isEqualTo(WHOLE);
  }

  @Test
  void windowsLineEndsAndAMissingLastLineEndAreFine() throws Exception {
    assertThat(ReadFile.csv(EXAMPLE.strip().replace("\n", "\r\n"))).isEqualTo(WHOLE);
  }

  @Test
  void theSameInJsonIsWhole() throws Exception {
    assertThat(
            ReadFile.jsonl(
                """
                {"line":"H","format":"clg-jsonl-1","source":"LK-PGW-01","sequence":"000042","madeAt":"2027-01-16T09:00:00Z"}
                {"line":"R","recordId":"rec-000001","identifierKind":"SUPI","identifier":"imsi-001010000000001","ratingGroup":10,"start":"2027-01-16T08:00:00Z","seconds":600,"uplink":1048576,"downlink":4194304,"network":"00101","chargingId":"ch-77001","part":1,"last":"F"}
                {"line":"R","recordId":"rec-000002","identifierKind":"MSISDN","identifier":"+9995550100","ratingGroup":30,"start":"2027-01-16T08:05:00Z","seconds":125,"otherUnits":125,"network":"00101","chargingId":"ch-77002","part":1,"last":"F"}
                {"line":"T","records":2,"units":5243005}
                """))
        .isEqualTo(WHOLE);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "T|2|5243004",
        "T|1|5243005",
        "T|3|5243005",
        "T|-2|5243005",
        "T||",
        "T|2|5243005.0"
      })
  void aWrongTrailerRefusesTheFile(String trailer) {
    FileRefused refused =
        catchThrowableOfType(
            FileRefused.class, () -> ReadFile.csv(EXAMPLE.replace("T|2|5243005", trailer)));

    assertThat(refused.reason()).isEqualTo(Reason.FILE_TRAILER_MISMATCH);
    assertThat(refused.line()).isEqualTo(4);
  }
}
