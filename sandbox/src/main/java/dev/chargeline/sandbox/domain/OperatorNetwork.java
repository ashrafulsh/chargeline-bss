package dev.chargeline.sandbox.domain;

import dev.chargeline.sandbox.domain.Command.Barred;
import dev.chargeline.sandbox.domain.Line.State;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

public final class OperatorNetwork {

  public record Judged(Command command, Answer answer, Line line) {}

  private static final Set<String> PROFILES = Set.of("MB-50", "MB-100", "MB-300", "FB-250");
  private static final String REFUSED_NUMBERS = "99";

  private final Map<String, Judged> commands = new HashMap<>();
  private final Map<UUID, Line> lines = new HashMap<>();

  public void remember(Judged known) {
    commands.put(known.command().commandId(), known);
    lines.put(known.line().lineRef(), known.line());
  }

  public Judged judge(Command command, Instant now) {
    Judged known = commands.get(command.commandId());
    if (known != null) {
      return known.command().equals(command)
          ? known
          : new Judged(
              command, answer(command, Answer.OTHER_CONTENT, known.line(), now), known.line());
    }
    Line before =
        lines.getOrDefault(
            command.lineRef(),
            new Line(command.lineRef(), State.INACTIVE, null, null, null, null, Barred.NONE, 0));
    String code = codeFor(command, before);
    Line after =
        switch (code) {
          case Answer.OLDER -> before;
          case Answer.DONE -> changed(before, command);
          default -> before.judged(command.lineSeq());
        };
    Judged judged = new Judged(command, answer(command, code, after, now), after);
    remember(judged);
    return judged;
  }

  public Optional<Answer> answerTo(String commandId) {
    return Optional.ofNullable(commands.get(commandId)).map(Judged::answer);
  }

  public Optional<Line> line(UUID lineRef) {
    return Optional.ofNullable(lines.get(lineRef));
  }

  public List<Line> lines(UUID after, int size) {
    return lines.values().stream()
        .filter(line -> line.lineRef().toString().compareTo(after.toString()) > 0)
        .sorted(Comparator.comparing(line -> line.lineRef().toString()))
        .limit(size)
        .toList();
  }

  private String codeFor(Command command, Line line) {
    if (command.lineSeq() <= line.lineSeq()) {
      return Answer.OLDER;
    }
    return switch (command.kind()) {
      case ACTIVATE -> codeForActivation(command, line);
      case MODIFY -> line.isActive() ? profileCode(command.profile()) : Answer.LINE;
      case SET_STATE -> line.isActive() ? Answer.DONE : Answer.LINE;
      case DEACTIVATE -> Answer.DONE;
    };
  }

  private String codeForActivation(Command command, Line line) {
    if (command.msisdn() != null && command.msisdn().endsWith(REFUSED_NUMBERS)) {
      return Answer.NUMBER;
    }
    if (line.isActive() && !line.usesTheSame(command)) {
      return Answer.LINE;
    }
    if (isInUse(command, command.msisdn(), Line::msisdn)
        || isInUse(command, command.accessRef(), Line::accessRef)) {
      return Answer.NUMBER;
    }
    if (isInUse(command, command.supi(), Line::supi)) {
      return Answer.SIM;
    }
    return profileCode(command.profile());
  }

  private boolean isInUse(Command command, String wanted, Function<Line, String> which) {
    return wanted != null
        && lines.values().stream()
            .anyMatch(
                other ->
                    other.isActive()
                        && !other.lineRef().equals(command.lineRef())
                        && wanted.equals(which.apply(other)));
  }

  private static String profileCode(String profile) {
    return profile != null && PROFILES.contains(profile) ? Answer.DONE : Answer.PROFILE;
  }

  private static Line changed(Line before, Command command) {
    return switch (command.kind()) {
      case ACTIVATE ->
          new Line(
              command.lineRef(),
              State.ACTIVE,
              command.supi(),
              command.msisdn(),
              command.accessRef(),
              command.profile(),
              command.barred(),
              command.lineSeq());
      case MODIFY -> with(before, State.ACTIVE, command.profile(), command);
      case SET_STATE -> with(before, State.ACTIVE, before.profile(), command);
      case DEACTIVATE -> with(before, State.INACTIVE, before.profile(), command);
    };
  }

  private static Line with(Line line, State state, String profile, Command command) {
    return new Line(
        line.lineRef(),
        state,
        line.supi(),
        line.msisdn(),
        line.accessRef(),
        profile,
        command.kind() == Command.Kind.DEACTIVATE ? line.barred() : command.barred(),
        command.lineSeq());
  }

  private static Answer answer(Command command, String code, Line line, Instant now) {
    return new Answer(command.commandId(), code, line.barred(), now);
  }
}
