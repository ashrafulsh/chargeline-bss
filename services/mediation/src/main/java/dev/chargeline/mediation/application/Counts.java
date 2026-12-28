package dev.chargeline.mediation.application;

import dev.chargeline.mediation.application.Intake.Result;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Counts {

  record OfFile(UUID fileId, long accepted, long duplicate, long suspended) {}

  record OfDay(
      UUID sourceId, LocalDate day, long accepted, long duplicate, long suspended, long rejected) {}

  private record Day(UUID source, LocalDate day) {}

  private final Map<UUID, Map<Result, Long>> files = new HashMap<>();
  private final Map<Day, Map<Result, Long>> days = new HashMap<>();

  void add(UUID source, UUID file, LocalDate day, Result result, long records) {
    if (file != null) {
      files
          .computeIfAbsent(file, known -> new EnumMap<>(Result.class))
          .merge(result, records, Long::sum);
    }
    days.computeIfAbsent(new Day(source, day), known -> new EnumMap<>(Result.class))
        .merge(result, records, Long::sum);
  }

  List<OfFile> files() {
    return files.entrySet().stream()
        .map(
            file ->
                new OfFile(
                    file.getKey(),
                    of(file.getValue(), Result.ACCEPTED),
                    of(file.getValue(), Result.DUPLICATE),
                    of(file.getValue(), Result.SUSPENDED)))
        .toList();
  }

  List<OfDay> days() {
    return days.entrySet().stream()
        .map(
            day ->
                new OfDay(
                    day.getKey().source(),
                    day.getKey().day(),
                    of(day.getValue(), Result.ACCEPTED),
                    of(day.getValue(), Result.DUPLICATE),
                    of(day.getValue(), Result.SUSPENDED),
                    0))
        .toList();
  }

  private static long of(Map<Result, Long> counts, Result result) {
    return counts.getOrDefault(result, 0L);
  }
}
