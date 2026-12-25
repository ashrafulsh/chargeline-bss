package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.Repair.CHANGE_NUMBER;
import static dev.chargeline.commerce.domain.Repair.CHANGE_SIM;
import static dev.chargeline.commerce.domain.Repair.MARK_DONE;
import static dev.chargeline.commerce.domain.Repair.RETRY;
import static dev.chargeline.commerce.domain.Repair.ROLL_BACK;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public enum FalloutCode {
  NUMBER_REFUSED("NET-409-NUMBER", CHANGE_NUMBER, ROLL_BACK),
  SIM_REFUSED("NET-409-SIM", CHANGE_SIM, ROLL_BACK),
  PROFILE_UNKNOWN("NET-422-PROFILE", RETRY, ROLL_BACK),
  TECH_EXHAUSTED("TECH-EXHAUSTED", RETRY, MARK_DONE, ROLL_BACK),
  LINE_BUSY("LINE-BUSY", RETRY),
  STATE_MISMATCH("STATE-MISMATCH", MARK_DONE, ROLL_BACK);

  private static final Set<TaskKind> ONLY_FORWARD =
      Set.of(TaskKind.NETWORK_SET_STATE, TaskKind.NETWORK_DEACTIVATE);
  private static final Set<Repair> FORWARD = Set.of(RETRY, MARK_DONE);

  private final String code;
  private final Set<Repair> repairs;

  FalloutCode(String code, Repair... repairs) {
    this.code = code;
    this.repairs = Set.of(repairs);
  }

  public String code() {
    return code;
  }

  public Set<Repair> repairs(TaskKind task, boolean compensation) {
    if (this == LINE_BUSY) {
      return repairs;
    }
    if (compensation && task == TaskKind.COLLECT_PREPAID) {
      return Set.of(RETRY);
    }
    if (compensation || ONLY_FORWARD.contains(task)) {
      return FORWARD;
    }
    return task.isInTheNetwork()
        ? repairs
        : repairs.stream()
            .filter(repair -> repair != MARK_DONE)
            .collect(Collectors.toUnmodifiableSet());
  }

  public static FalloutCode of(String code) {
    return known(code).orElseThrow();
  }

  public static FalloutCode ofRefusal(String answer) {
    return known(answer).orElse(STATE_MISMATCH);
  }

  private static Optional<FalloutCode> known(String code) {
    return Arrays.stream(values()).filter(known -> known.code.equals(code)).findFirst();
  }

  public static Duration timeFor(CustomerSegment segment, boolean opensALine) {
    if (opensALine) {
      return Duration.ofHours(1);
    }
    return segment == CustomerSegment.BUSINESS ? Duration.ofHours(2) : Duration.ofHours(4);
  }
}
