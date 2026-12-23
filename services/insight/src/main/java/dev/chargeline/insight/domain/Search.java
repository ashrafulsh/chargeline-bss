package dev.chargeline.insight.domain;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

public record Search(
    String subjectType,
    String subjectId,
    String actor,
    String action,
    LocalDate from,
    LocalDate to) {

  public Map<String, Object> fields() {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("subjectType", subjectType);
    fields.put("subjectId", subjectId);
    fields.put("actor", actor);
    fields.put("action", action);
    fields.put("from", from == null ? null : from.toString());
    fields.put("to", to == null ? null : to.toString());
    fields.values().removeIf(value -> value == null);
    return fields;
  }
}
