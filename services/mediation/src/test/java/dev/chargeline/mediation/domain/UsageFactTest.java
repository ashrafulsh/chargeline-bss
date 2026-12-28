package dev.chargeline.mediation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.mediation.domain.FileLine.Usage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UsageFactTest {

  private static final Instant NOW = Instant.parse("2027-01-16T09:30:00Z");
  private static final List<String> NAMES =
      List.of(
          "recordId",
          "identifierKind",
          "identifier",
          "ratingGroup",
          "start",
          "seconds",
          "uplink",
          "downlink",
          "otherUnits",
          "network",
          "chargingId",
          "part",
          "last");

  @ParameterizedTest
  @CsvSource(
      delimiter = ';',
      value = {
        "recordId;''",
        "recordId;a b",
        "recordId;=1",
        "identifierKind;IMEI",
        "identifier;''",
        "ratingGroup;x",
        "ratingGroup;-1",
        "start;2027-02-30T08:00:00Z",
        "start;2027-01-16T08:00:00+01:00",
        "start;1999-01-16T08:00:00Z",
        "seconds;86401",
        "seconds;-1",
        "seconds;1.5",
        "uplink;9007199254740993",
        "uplink;-5",
        "downlink;9007199254740992",
        "network;0010",
        "chargingId;''",
        "part;0",
        "last;X"
      })
  void aWrongValueIsNoFact(String field, String value) {
    assertThat(UsageFact.of(usage(field, value), true)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = ';',
      value = {
        "seconds;0",
        "seconds;86400",
        "uplink;''",
        "uplink;0",
        "uplink;9007199254740987",
        "network;''",
        "network;001010",
        "part;2",
        "last;P",
        "start;2027-01-16T08:00:00.5Z"
      })
  void theEdgesAreFacts(String field, String value) {
    assertThat(UsageFact.of(usage(field, value), true)).isPresent();
  }

  @Test
  void usageWithoutAnyUnitsIsNoFact() {
    assertThat(UsageFact.of(usage("uplink", "", "downlink", ""), true)).isEmpty();
  }

  @Test
  void theChargingIdIsNeededOnlyBesideLiveCharging() {
    assertThat(UsageFact.of(usage("chargingId", ""), false)).isPresent();
  }

  @ParameterizedTest
  @CsvSource({
    "2027-01-16T09:35:00Z, 10, ",
    "2027-01-16T09:35:01Z, 10, FUTURE_EVENT",
    "2026-10-18T09:30:00Z, 10, ",
    "2026-10-18T09:29:59Z, 10, TOO_OLD",
    "2027-01-16T08:00:00Z, 11, UNKNOWN_RATING_GROUP"
  })
  void theClockAndTheGroupDecide(String start, String group, Suspicion expected) {
    UsageFact fact = UsageFact.of(usage("start", start, "ratingGroup", group), true).orElseThrow();

    assertThat(fact.suspicion(NOW, NOW).orElse(null)).isEqualTo(expected);
  }

  @Test
  void aLateRepairDoesNotMakeARecordTooOld() {
    UsageFact fact = UsageFact.of(usage(), true).orElseThrow();

    assertThat(fact.suspicion(NOW, NOW.plus(Duration.ofDays(120)))).isEmpty();
  }

  @Test
  void theKeyIsTheHashOfSourceRecordAndPart() throws Exception {
    UsageFact fact = UsageFact.of(usage("part", "2"), true).orElseThrow();

    assertThat(fact.key("LK-PGW-01"))
        .isEqualTo(
            MessageDigest.getInstance("SHA-256")
                .digest("LK-PGW-01|rec-1|2".getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void valuesThatMoveBetweenFieldsChangeTheContent() {
    assertThat(UsageFact.contentHash(usage("uplink", "12", "downlink", "5")))
        .isNotEqualTo(UsageFact.contentHash(usage("uplink", "1", "downlink", "25")));
  }

  private static Usage usage(String... changes) {
    List<String> values =
        new ArrayList<>(
            List.of(
                "rec-1",
                "MSISDN",
                "+9995550100",
                "10",
                "2027-01-16T08:00:00Z",
                "600",
                "5",
                "5",
                "",
                "00101",
                "ch-1",
                "1",
                "F"));
    for (int no = 0; no < changes.length; no += 2) {
      values.set(NAMES.indexOf(changes[no]), changes[no + 1]);
    }
    return new Usage(
        values.get(0),
        values.get(1),
        values.get(2),
        values.get(3),
        values.get(4),
        values.get(5),
        values.get(6),
        values.get(7),
        values.get(8),
        values.get(9),
        values.get(10),
        values.get(11),
        values.get(12));
  }
}
