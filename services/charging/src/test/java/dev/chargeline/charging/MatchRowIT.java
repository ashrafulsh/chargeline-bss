package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.TestCertificates;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

class MatchRowIT extends NetworkTest {

  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");
  private static final Long ID = 4711L;

  private record Step(String name, Runnable effect) {}

  private final Map<String, String> places = new HashMap<>();
  private UUID line;

  @BeforeEach
  void afterItAll() {
    itIs("2027-01-12T10:00:00Z");
  }

  @Test
  void aRecordAndALateReleaseAreOneSession() {
    for (Instant end : List.of(at(601), START.plusMillis(600_400))) {
      everyOrder(
          10,
          file("record", ID, 10, 0, 600, true),
          new Step("release", () -> ends("lost", ID, 2, 10, end, end)));
    }
    everyOrder(
        10,
        file("record", ID, 10, 0, 600, true),
        new Step("release", () -> ends("lost", ID, 2, 10, null, at(4200))));
  }

  @Test
  void twoMessagesWithOneIdStayTwo() {
    for (int apart : List.of(30, 300)) {
      everyOrder(
          2,
          new Step("first", () -> send(BASE, message(line, ID, at(0), at(0)))),
          new Step("second", () -> send(BASE, message(line, ID, at(apart), at(apart)))),
          new Step("record 1", () -> recorded(line, ID, 40, 1, at(0), at(0), true)),
          new Step("record 2", () -> recorded(line, ID, 40, 1, at(apart), at(apart), true)));
    }
  }

  @Test
  void withoutAnIdOnlyTheFileCounts() {
    everyOrder(
        20,
        new Step(
            "create",
            () ->
                assertThat(send(BASE, opening(null, at(0), false)).cause())
                    .isEqualTo("CHARGING_FAILED")),
        file("record 1", null, 10, 0, 600, true),
        file("record 2", null, 10, 600, 1200, true));
  }

  @Test
  void anIdThatComesBackAfterFiveMinutesIsAnotherSession() {
    inOrder(
        180,
        opens("a", ID, 0),
        ends("a", 2, 100, 600),
        opens("b", ID, 900),
        ends("b", 2, 80, 1500),
        file("record a", ID, 100, 0, 600, true),
        file("record b", ID, 80, 900, 1500, true));
    inOrder(
        180,
        opens("a", ID, 0),
        ends("a", 2, 100, 600),
        opens("b", ID, 900),
        ends("b", 2, 80, 1500),
        file("record b", ID, 80, 900, 1500, true),
        file("record a", ID, 100, 0, 600, true));
  }

  @Test
  void aSessionEndsWhenItWasLastUsedNotWhenItsReleaseWasSent() {
    inOrder(
        180,
        opens("a", ID, 0),
        new Step("late release a", () -> ends("a", ID, 2, 100, at(600), at(4200))),
        file("record of b, which was never live", ID, 80, 900, 1500, true),
        file("record a", ID, 100, 0, 600, true));
  }

  @Test
  void aNetworkFunctionThatStartsAgainDoesNotLoseTheFirstSession() {
    Step first = file("record a", ID, 50, 0, 300, true);
    Step second = file("record b", ID, 80, 600, 1200, true);
    for (List<Step> files : List.of(List.of(first, second), List.of(second, first))) {
      inOrder(
          130,
          opens("a", ID, 0),
          new Step("use a", () -> uses("a", 2, 50, 300)),
          opens("b", ID, 600),
          ends("b", 2, 80, 1200),
          files.getFirst(),
          files.getLast());
    }
  }

  @Test
  void sessionsOfAClientWithoutFilesStandAlone() {
    itIs("2027-01-12T10:00:00Z");
    line = lineOf("POSTPAID", "0.00", 1000, false, "0");
    networkFunction = register(operator, TestCertificates.CLIENT, false);
    opens("a", null, 0).effect().run();
    ends("a", 2, 100, 600).effect().run();
    opens("b", null, 700).effect().run();
    ends("b", 2, 50, 900).effect().run();
    assertThat(charged(line)).isEqualTo(150);

    recorded(line, null, 10, 20, at(0), at(600), true);

    assertThat(charged(line)).isEqualTo(170);
    assertThat(
            owner()
                .queryForObject(
                    "select count(*) from usage_match where subscription_id = ?",
                    Integer.class,
                    line))
        .isEqualTo(3);
  }

  @Test
  void fiveDaysOfOneSessionCountOnceEach() {
    List<Step> steps = new ArrayList<>();
    for (int day = 0; day < 5; day++) {
      steps.add(file("record " + day, ID, 10, day * 86_400, (day + 1) * 86_400, day == 4));
    }
    steps.add(opens("a", ID, 0));
    for (int day = 0; day < 4; day++) {
      int number = day;
      steps.add(new Step("use " + day, () -> uses("a", number + 2, 10, (number + 1) * 86_400 - 1)));
    }
    steps.add(ends("a", 6, 10, 5 * 86_400));

    inOrder(50, steps.toArray(Step[]::new));
  }

  @Test
  void fiveSessionsOfFiveDaysWithOneIdCountOnceEach() {
    List<Step> steps = new ArrayList<>();
    for (int day = 0; day < 5; day++) {
      steps.add(file("record " + day, ID, 10 + day, day * 86_400, day * 86_400 + 3600, true));
    }
    for (int day = 0; day < 5; day++) {
      steps.add(opens("day " + day, ID, day * 86_400));
      steps.add(ends("day " + day, 2, 10 + day, day * 86_400 + 3600));
    }

    inOrder(60, steps.toArray(Step[]::new));
  }

  @Test
  void aCreateThatComesAfterTheRecordFindsIt() {
    Step record = file("record", ID, 10, 0, 600, true);
    Step release = ends("a", 2, 10, 600);
    inOrder(10, record, opens("a", ID, 3), release);
    Step again = new Step("create again", () -> keep("a", send(BASE, opening(ID, at(1800), true))));
    inOrder(10, record, again, release);
    inOrder(10, again, release, record);
    inOrder(10, again, record, release);
  }

  @Test
  void aRecordBeforeTheLiveReportLeavesOnlyWhatIsBeyondIt() {
    for (int live : List.of(10, 12)) {
      inOrder(
          Math.max(10, live),
          file("record", ID, 10, 0, 600, true),
          opens("a", ID, 0),
          ends("a", 2, live, 600));
      assertThat(charges(line)).isEqualTo(live == 10 ? 1 : 2);
    }
  }

  @Test
  void theLargerTotalCountsWhateverComesFirst() {
    everyOrder(
        20,
        file("part 1", ID, 10, 0, 300, false),
        new Step("live part 2", () -> ends("lost", ID, 2, 10, at(600), at(600))),
        file("part 2", ID, 10, 300, 600, true));
  }

  @Test
  void aMessageAndItsRecordAreOneWithinAMinute() {
    for (int apart : List.of(0, 59, 61)) {
      everyOrder(
          apart > 60 ? 2 : 1,
          new Step("live", () -> send(BASE, message(line, ID, at(0), at(0)))),
          new Step("record", () -> recorded(line, ID, 40, 1, at(apart), at(apart), true)));
    }
  }

  @Test
  void aRecordFindsItsMessageAmongMany() {
    line = lineOf("POSTPAID", "0.00", 1000, false, "0");
    for (int number = 0; number < 110; number++) {
      Instant sent = START.plusMillis(200L * number);
      assertThat(send(BASE, message(line, 5000L + number, sent, sent)).status()).isEqualTo(201);
    }

    recorded(line, 5000L, 40, 1, at(30), at(30), true);

    assertThat(charged(line)).isEqualTo(110);
  }

  @Test
  void aMessageThatIsSentAgainMuchLaterFindsItsRecordByTheId() {
    Step record = new Step("record", () -> recorded(line, ID, 40, 1, at(0), at(0), true));
    Step late = againAt(2400);
    everyOrder(1, record, late);
    everyOrder(2, record, late, againAt(2500));
  }

  private Step againAt(int second) {
    return new Step(
        "again at " + second,
        () ->
            assertThat(
                    send(
                            BASE,
                            message(line, ID, at(second), null)
                                .put("retransmissionIndicator", true))
                        .status())
                .isEqualTo(201));
  }

  private Step opens(String name, Long id, int second) {
    return new Step("open " + name, () -> keep(name, send(BASE, opening(id, at(second), false))));
  }

  private Step ends(String name, int sequence, long units, int second) {
    return new Step(
        "end " + name, () -> ends(name, ID, sequence, units, at(second), at(second + 1)));
  }

  private void ends(
      String name, Long id, int sequence, long units, Instant happened, Instant sent) {
    ObjectNode report =
        sentAt(withId(using(report(sequence), 10, sequence, units), id), sent)
            .put("subscriberIdentifier", subscriber(line));
    if (happened != null) {
      ((ObjectNode) report.at("/multipleUnitUsage/0/usedUnitContainer/0"))
          .put("triggerTimestamp", happened.toString());
    }
    assertThat(send(place(name) + "/release", report).status()).isEqualTo(204);
  }

  private void uses(String name, int sequence, long units, int second) {
    ObjectNode report = sentAt(using(report(sequence), 10, sequence, units), at(second));
    assertThat(send(place(name) + "/update", report).status()).isEqualTo(200);
  }

  private Step file(String name, Long id, long units, int start, int end, boolean isFinal) {
    return new Step(name, () -> recorded(line, id, 10, units, at(start), at(end), isFinal));
  }

  private ObjectNode opening(Long id, Instant sent, boolean isAgain) {
    return sentAt(withId(asking(report(1), 10), id), sent)
        .put("subscriberIdentifier", subscriber(line))
        .put("retransmissionIndicator", isAgain);
  }

  private void keep(String name, Reply created) {
    assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
    places.put(name, created.location());
  }

  private String place(String name) {
    return places.computeIfAbsent(name, _ -> BASE + "/" + UUID.randomUUID());
  }

  private void everyOrder(long expected, Step... steps) {
    everyOrder(expected, new ArrayList<>(), new ArrayList<>(List.of(steps)));
  }

  private void everyOrder(long expected, List<Step> taken, List<Step> left) {
    if (left.isEmpty()) {
      inOrder(expected, taken.toArray(Step[]::new));
      return;
    }
    for (Step next : List.copyOf(left)) {
      List<Step> now = new ArrayList<>(taken);
      now.add(next);
      List<Step> rest = new ArrayList<>(left);
      rest.remove(next);
      everyOrder(expected, now, rest);
    }
  }

  private void inOrder(long expected, Step... steps) {
    places.clear();
    line = lineOf("POSTPAID", "0.00", 1000, false, "0");
    for (Step step : steps) {
      step.effect().run();
    }
    assertThat(charged(line))
        .as(List.of(steps).stream().map(Step::name).toList().toString())
        .isEqualTo(expected);
    everythingAddsUp();
  }

  private static Instant at(int second) {
    return START.plusSeconds(second);
  }
}
