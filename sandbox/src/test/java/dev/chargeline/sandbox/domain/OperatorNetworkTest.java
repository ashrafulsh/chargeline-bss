package dev.chargeline.sandbox.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.sandbox.domain.Command.Barred;
import dev.chargeline.sandbox.domain.Command.Kind;
import dev.chargeline.sandbox.domain.Line.State;
import dev.chargeline.sandbox.domain.OperatorNetwork.Judged;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OperatorNetworkTest {

  private static final Instant NOW = Instant.parse("2027-01-16T09:00:00Z");
  private static final UUID LINE = new UUID(1, 1);
  private static final UUID OTHER = new UUID(1, 2);
  private static final String SUPI = "imsi-999010000000001";
  private static final String NUMBER = "+9995550301";

  private final OperatorNetwork network = new OperatorNetwork();

  @Test
  void aLineIsActivatedChangedBarredAndEnded() {
    assertThat(code(activate("a", LINE, 1, SUPI, NUMBER))).isEqualTo(Answer.DONE);
    assertThat(line(LINE))
        .isEqualTo(new Line(LINE, State.ACTIVE, SUPI, NUMBER, null, "MB-100", Barred.NONE, 1));
    assertThat(code(command("b", LINE, 2, Kind.MODIFY, "MB-300", Barred.ALL)))
        .isEqualTo(Answer.DONE);
    assertThat(line(LINE).profile()).isEqualTo("MB-300");
    assertThat(line(LINE).barred()).isEqualTo(Barred.ALL);
    assertThat(code(command("c", LINE, 3, Kind.SET_STATE, null, Barred.OUTGOING)))
        .isEqualTo(Answer.DONE);
    assertThat(line(LINE).profile()).isEqualTo("MB-300");
    assertThat(line(LINE).barred()).isEqualTo(Barred.OUTGOING);
    assertThat(code(command("d", LINE, 4, Kind.DEACTIVATE, null, null))).isEqualTo(Answer.DONE);
    assertThat(line(LINE).state()).isEqualTo(State.INACTIVE);
  }

  @Test
  void aRepeatedCommandGetsItsFirstAnswerAndChangesNothing() {
    Command first = activate("a", LINE, 1, SUPI, NUMBER);
    Judged judged = network.judge(first, NOW);
    code(command("b", LINE, 2, Kind.SET_STATE, null, Barred.ALL));
    assertThat(network.judge(first, NOW.plusSeconds(9))).isEqualTo(judged);
    assertThat(line(LINE).barred()).isEqualTo(Barred.ALL);
    assertThat(network.answerTo("a")).contains(judged.answer());
    assertThat(network.answerTo("z")).isEmpty();
  }

  @Test
  void oneIdBelongsToOneContent() {
    code(activate("a", LINE, 1, SUPI, NUMBER));
    assertThat(code(command("a", LINE, 2, Kind.SET_STATE, null, Barred.ALL)))
        .isEqualTo(Answer.OTHER_CONTENT);
    assertThat(line(LINE).barred()).isEqualTo(Barred.NONE);
    assertThat(network.answerTo("a").orElseThrow().code()).isEqualTo(Answer.DONE);
  }

  @Test
  void anOlderCommandLosesInWhicheverOrderTheTwoArrive() {
    assertThat(code(command("undo", LINE, 2, Kind.DEACTIVATE, null, null))).isEqualTo(Answer.DONE);
    assertThat(code(activate("late", LINE, 1, SUPI, NUMBER))).isEqualTo(Answer.OLDER);
    assertThat(line(LINE).state()).isEqualTo(State.INACTIVE);
    assertThat(line(LINE).lineSeq()).isEqualTo(2);
    assertThat(code(activate("same", LINE, 2, SUPI, NUMBER))).isEqualTo(Answer.OLDER);
    assertThat(code(activate("next", LINE, 3, SUPI, NUMBER))).isEqualTo(Answer.DONE);
  }

  @Test
  void aRefusedCommandCountsAsJudged() {
    assertThat(code(activate("a", LINE, 5, SUPI, "+9995550399"))).isEqualTo(Answer.NUMBER);
    assertThat(line(LINE).state()).isEqualTo(State.INACTIVE);
    assertThat(code(activate("b", LINE, 4, SUPI, NUMBER))).isEqualTo(Answer.OLDER);
    assertThat(code(activate("c", LINE, 6, SUPI, NUMBER))).isEqualTo(Answer.DONE);
  }

  @Test
  void aSecondActivationOfTheSameLineIsASuccess() {
    code(activate("a", LINE, 1, SUPI, NUMBER));
    assertThat(code(activate("b", LINE, 2, SUPI, NUMBER))).isEqualTo(Answer.DONE);
    assertThat(code(activate("c", LINE, 3, SUPI, "+9995550302"))).isEqualTo(Answer.LINE);
  }

  @Test
  void aNumberASimAndAnAccessServeOneActiveLine() {
    code(activate("a", LINE, 1, SUPI, NUMBER));
    assertThat(code(activate("b", OTHER, 1, "imsi-999010000000002", NUMBER)))
        .isEqualTo(Answer.NUMBER);
    assertThat(code(activate("c", OTHER, 2, SUPI, "+9995550302"))).isEqualTo(Answer.SIM);
    code(command("d", LINE, 2, Kind.DEACTIVATE, null, null));
    assertThat(code(activate("e", OTHER, 3, SUPI, NUMBER))).isEqualTo(Answer.DONE);
    UUID house = new UUID(1, 3);
    UUID flat = new UUID(1, 4);
    assertThat(code(broadband("f", house, 1))).isEqualTo(Answer.DONE);
    assertThat(code(broadband("g", flat, 1))).isEqualTo(Answer.NUMBER);
  }

  @Test
  void aProfileThatNobodyKnowsIsRefused() {
    assertThat(
            code(
                new Command(
                    "a", LINE, 1, Kind.ACTIVATE, SUPI, NUMBER, null, "MB-9", Barred.NONE, true)))
        .isEqualTo(Answer.PROFILE);
    code(activate("b", LINE, 2, SUPI, NUMBER));
    assertThat(code(command("c", LINE, 3, Kind.MODIFY, null, Barred.NONE)))
        .isEqualTo(Answer.PROFILE);
    assertThat(line(LINE).profile()).isEqualTo("MB-100");
  }

  @Test
  void aLineThatIsNotThereCannotBeChangedButCanBeEnded() {
    assertThat(code(command("a", LINE, 1, Kind.MODIFY, "MB-50", Barred.NONE)))
        .isEqualTo(Answer.LINE);
    assertThat(code(command("b", LINE, 2, Kind.SET_STATE, null, Barred.ALL)))
        .isEqualTo(Answer.LINE);
    assertThat(code(command("c", LINE, 3, Kind.DEACTIVATE, null, null))).isEqualTo(Answer.DONE);
  }

  @Test
  void theListGoesOnBehindTheLastLine() {
    code(activate("a", OTHER, 1, "imsi-999010000000002", "+9995550302"));
    code(activate("b", LINE, 1, SUPI, NUMBER));
    assertThat(network.lines(new UUID(0, 0), 1)).extracting(Line::lineRef).containsExactly(LINE);
    assertThat(network.lines(LINE, 5)).extracting(Line::lineRef).containsExactly(OTHER);
  }

  @Test
  void whatWasWrittenDownMakesTheSameNetworkAgain() {
    List<Judged> written = new ArrayList<>();
    written.add(network.judge(activate("a", LINE, 1, SUPI, NUMBER), NOW));
    written.add(network.judge(command("b", LINE, 2, Kind.SET_STATE, null, Barred.ALL), NOW));
    OperatorNetwork again = new OperatorNetwork();
    written.forEach(again::remember);
    assertThat(again.line(LINE)).isEqualTo(network.line(LINE));
    assertThat(again.answerTo("a")).isEqualTo(network.answerTo("a"));
    assertThat(again.judge(activate("c", LINE, 2, SUPI, NUMBER), NOW).answer().code())
        .isEqualTo(Answer.OLDER);
  }

  private String code(Command command) {
    return network.judge(command, NOW).answer().code();
  }

  private Line line(UUID ref) {
    return network.line(ref).orElseThrow();
  }

  private static Command activate(String id, UUID line, long seq, String supi, String number) {
    return new Command(
        id, line, seq, Kind.ACTIVATE, supi, number, null, "MB-100", Barred.NONE, true);
  }

  private static Command broadband(String id, UUID line, long seq) {
    return new Command(
        id, line, seq, Kind.ACTIVATE, null, null, "DOCK-1", "FB-250", Barred.NONE, true);
  }

  private static Command command(
      String id, UUID line, long seq, Kind kind, String profile, Barred barred) {
    return new Command(id, line, seq, kind, null, null, null, profile, barred, true);
  }
}
