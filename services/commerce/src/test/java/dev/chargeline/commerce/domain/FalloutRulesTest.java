package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Repair.MARK_DONE;
import static dev.chargeline.commerce.domain.Repair.RETRY;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class FalloutRulesTest {

  @ParameterizedTest
  @CsvSource({
    "NUMBER_REFUSED,CHANGE_NUMBER ROLL_BACK",
    "SIM_REFUSED,CHANGE_SIM ROLL_BACK",
    "PROFILE_UNKNOWN,RETRY ROLL_BACK",
    "TECH_EXHAUSTED,RETRY MARK_DONE ROLL_BACK",
    "LINE_BUSY,RETRY",
    "STATE_MISMATCH,MARK_DONE ROLL_BACK"
  })
  void everyCodeHasItsRepairs(FalloutCode code, String wanted) {
    assertThat(code.repairs(TaskKind.NETWORK_ACTIVATE, false)).isEqualTo(repairs(wanted));
  }

  @ParameterizedTest
  @EnumSource(value = FalloutCode.class, mode = EnumSource.Mode.EXCLUDE, names = "LINE_BUSY")
  void aStateOrderAndAnEndHaveNoWayBack(FalloutCode code) {
    assertThat(code.repairs(TaskKind.NETWORK_SET_STATE, false))
        .containsExactlyInAnyOrder(RETRY, MARK_DONE);
    assertThat(code.repairs(TaskKind.NETWORK_DEACTIVATE, false))
        .containsExactlyInAnyOrder(RETRY, MARK_DONE);
  }

  @ParameterizedTest
  @EnumSource(value = FalloutCode.class, mode = EnumSource.Mode.EXCLUDE, names = "LINE_BUSY")
  void aCompensationIsSentAgainOrMarkedDone(FalloutCode code) {
    assertThat(code.repairs(TaskKind.NETWORK_ACTIVATE, true))
        .containsExactlyInAnyOrder(RETRY, MARK_DONE);
  }

  @Test
  void moneyIsNeverGivenBackByAWord() {
    assertThat(FalloutCode.TECH_EXHAUSTED.repairs(TaskKind.COLLECT_PREPAID, true))
        .containsExactly(RETRY);
    assertThat(FalloutCode.TECH_EXHAUSTED.repairs(TaskKind.COLLECT_PREPAID, false))
        .containsExactlyInAnyOrder(RETRY, Repair.ROLL_BACK);
  }

  @ParameterizedTest
  @EnumSource(TaskKind.class)
  void anOrderThatWaitsForALineIsOnlyTriedAgain(TaskKind kind) {
    assertThat(FalloutCode.LINE_BUSY.repairs(kind, false)).containsExactly(RETRY);
  }

  @Test
  void ourOwnWorkIsNeverMarkedDone() {
    assertThat(FalloutCode.TECH_EXHAUSTED.repairs(TaskKind.APPLY_CHANGE, false))
        .containsExactlyInAnyOrder(RETRY, Repair.ROLL_BACK);
  }

  @ParameterizedTest
  @CsvSource({
    "NET-409-NUMBER,NUMBER_REFUSED",
    "NET-409-SIM,SIM_REFUSED",
    "NET-422-PROFILE,PROFILE_UNKNOWN",
    "NET-409-LINE,STATE_MISMATCH",
    "NET-499-NEW,STATE_MISMATCH"
  })
  void aRefusalOfTheNetworkHasACode(String answer, FalloutCode wanted) {
    assertThat(FalloutCode.ofRefusal(answer)).isEqualTo(wanted);
  }

  @Test
  void theCodesOutsideAreThoseOfThePlan() {
    assertThat(Arrays.stream(FalloutCode.values()).map(FalloutCode::code))
        .containsExactly(
            "NET-409-NUMBER",
            "NET-409-SIM",
            "NET-422-PROFILE",
            "TECH-EXHAUSTED",
            "LINE-BUSY",
            "STATE-MISMATCH");
  }

  @Test
  void theTimeToRepairFollowsTheCustomer() {
    assertThat(FalloutCode.timeFor(CustomerSegment.CONSUMER, false)).isEqualTo(Duration.ofHours(4));
    assertThat(FalloutCode.timeFor(CustomerSegment.BUSINESS, false)).isEqualTo(Duration.ofHours(2));
    assertThat(FalloutCode.timeFor(CustomerSegment.CONSUMER, true)).isEqualTo(Duration.ofHours(1));
  }

  private static Set<Repair> repairs(String names) {
    return Arrays.stream(names.split(" ")).map(Repair::valueOf).collect(Collectors.toSet());
  }
}
