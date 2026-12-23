package dev.chargeline.platform.messaging;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Map;

public record Change(
    String action,
    String subjectType,
    String subjectId,
    String reason,
    Map<String, ?> before,
    Map<String, ?> after) {

  public record Secret(Object value) {

    @JsonValue
    @Override
    public String toString() {
      return "***";
    }
  }

  public static Change of(String action, String subjectType, String subjectId) {
    return new Change(action, subjectType, subjectId, null, null, null);
  }

  public Change because(String why) {
    return new Change(action, subjectType, subjectId, why, before, after);
  }

  public Change from(Map<String, ?> old) {
    return new Change(action, subjectType, subjectId, reason, old, after);
  }

  public Change to(Map<String, ?> now) {
    return new Change(action, subjectType, subjectId, reason, before, now);
  }
}
