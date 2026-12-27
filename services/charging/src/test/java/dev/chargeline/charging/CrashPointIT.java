package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.chargeline.charging.DyingCharging.Point;
import dev.chargeline.platform.test.ChildJvm;
import dev.chargeline.platform.test.TestCertificates;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import tools.jackson.databind.node.ObjectNode;

class CrashPointIT extends NetworkTest {

  private static final String NOW = "2027-01-05T10:00:00Z";
  private static final Instant START = Instant.parse(NOW);
  private static final int LAST_WORDS = 8000;

  @Autowired private ConfigurableEnvironment settings;

  private final List<Process> children = new CopyOnWriteArrayList<>();

  @AfterEach
  void theChildrenEnd() {
    children.forEach(child -> child.destroyForcibly().onExit().join());
  }

  @Test
  void aReportCountsOnceWhereverTheServiceDies() throws Exception {
    itIs(NOW);
    List<String> withoutADeath = story(null);
    List<Point> points = List.of(Point.values());

    for (List<Point> three : List.of(points.subList(0, 3), points.subList(3, 6))) {
      List<Callable<List<String>>> stories = new ArrayList<>();
      three.forEach(point -> stories.add(() -> story(point)));
      assertThat(atTheSameTime(stories))
          .as(three.toString())
          .allSatisfy(story -> assertThat(story).isEqualTo(withoutADeath));
    }
  }

  @Test
  void aCreateAndAMessageWhoseAnswersWereLostHaveOneEffect() throws Exception {
    itIs(NOW);
    UUID line = lineWith("0.00", 100, false, "5.00");
    ObjectNode create = asking(report(1), 10).put("subscriberIdentifier", subscriber(line));
    dies(Point.AFTER_THE_COMMIT, BASE, create);
    ObjectNode message = message(line, 4712L, START, START);
    dies(Point.AFTER_THE_COMMIT, BASE, message);
    assertThat(sessions(line)).containsExactlyInAnyOrder("OPEN 1", "RELEASED 0");

    for (ObjectNode report : List.of(create, message)) {
      ObjectNode again = sentAt(report, START.plusSeconds(5)).put("retransmissionIndicator", true);
      assertThat(send(BASE, again).status()).isEqualTo(201);
    }

    assertThat(sessions(line)).containsExactlyInAnyOrder("OPEN 1", "RELEASED 0");
    assertThat(charges(line)).isEqualTo(1);
    everythingAddsUp();
  }

  private List<String> story(Point death) throws Exception {
    UUID line = lineWith("0.00", 3, false, "5.00");
    Reply created = open(line);
    ObjectNode report =
        asking(using(report(2), 10, 1, 4 * MIB), 10).put("subscriberIdentifier", subscriber(line));
    if (death != null) {
      dies(death, created.location() + "/update", report);
      assertThat(charges(line)).isEqualTo(death == Point.AFTER_THE_COMMIT ? 1 : 0);
    }
    Reply answer =
        untilTaken(
            created.location() + "/update", report.put("retransmissionIndicator", death != null));
    assertThat(answer.status()).isEqualTo(200);
    List<String> state = new ArrayList<>(List.of(answer.body().toString()));
    state.addAll(stateOf(line));
    release(created, using(report(3), 10, 2, MIB));
    state.addAll(stateOf(line));
    everythingAddsUp();
    return state;
  }

  private List<String> stateOf(UUID line) {
    List<String> state = new ArrayList<>(sessions(line));
    state.add(allowance(line));
    state.add(purse(line));
    state.add("active " + active(line));
    state.addAll(
        owner()
            .queryForList(
                """
                select e.kind || ' ' || e.d_used || ' ' || e.d_reserved
                  from balance_entry e join bucket b on b.id = e.bucket_id
                 where b.account_id = ? order by e.kind, e.d_used, e.d_reserved
                """,
                String.class,
                accountOf(line)));
    state.addAll(
        owner()
            .queryForList(
                """
                select type || ' ' || (payload ->> 'units') || ' ' || (payload ->> 'gross')
                  from outbox_event where event_key = ? and type = 'charge.recorded' order by id
                """,
                String.class,
                accountOf(line).toString()));
    return state;
  }

  private void dies(Point point, String path, ObjectNode report) throws Exception {
    int port = freePort();
    Process child = start(point, port);
    String address = "https://localhost:" + port + path;
    assertThatThrownBy(
            () ->
                sendTo(
                    address,
                    TestCertificates.CLIENT,
                    networkToken(networkFunction),
                    report.toString()))
        .isInstanceOf(UncheckedIOException.class);
    assertThat(child.waitFor(10, TimeUnit.SECONDS)).isTrue();
    assertThat(child.exitValue()).as(point.name()).isEqualTo(DyingCharging.DIED);
  }

  private Process start(Point point, int port) throws IOException {
    Map<String, String> environment = new HashMap<>();
    for (String name : List.of("test", "Dynamic Test Properties")) {
      var source = (EnumerablePropertySource<?>) settings.getPropertySources().get(name);
      for (String key : source.getPropertyNames()) {
        environment.put(key, String.valueOf(source.getProperty(key)));
      }
    }
    environment.put(DyingCharging.POINT, point.name());
    environment.put(DyingCharging.NOW, NOW);
    List<String> arguments = new ArrayList<>();
    environment.entrySet().stream()
        .filter(entry -> entry.getKey().contains("."))
        .forEach(entry -> arguments.add("--" + entry.getKey() + "=" + entry.getValue()));
    environment.keySet().removeIf(key -> key.contains("."));
    arguments.removeIf(argument -> argument.startsWith("--chargeline.nchf.port="));
    arguments.addAll(
        List.of(
            "--server.port=0",
            "--chargeline.nchf.port=" + port,
            "--chargeline.charging.warm-up=0s",
            "--chargeline.charging.renewal-pause=1h"));
    Path log = Path.of("target", "crash-point", point + ".log");
    Process child = ChildJvm.start(DyingCharging.class, log, environment, arguments);
    children.add(child);
    await()
        .atMost(Duration.ofSeconds(90))
        .until(
            () -> {
              assertThat(child.isAlive()).as(() -> theEndOf(point, child, log)).isTrue();
              try (Socket _ = new Socket("127.0.0.1", port)) {
                return true;
              } catch (IOException notYet) {
                return false;
              }
            });
    return child;
  }

  private static String theEndOf(Point point, Process child, Path log) {
    if (child.isAlive()) {
      return "the child service";
    }
    try {
      String said = Files.readString(log);
      return "the child service for %s ended with %d and said: %s"
          .formatted(
              point, child.exitValue(), said.substring(Math.max(0, said.length() - LAST_WORDS)));
    } catch (IOException failed) {
      throw new UncheckedIOException(failed);
    }
  }
}
