package dev.chargeline.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.zaxxer.hikari.HikariDataSource;
import dev.chargeline.platform.test.ContainerJvm;
import dev.chargeline.platform.test.LocalPostgres;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("measured")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BalanceLoadSpikeIT {

  private static final int ACCOUNTS = 300_000;
  private static final Path RESULTS = Path.of("target", "spikes", "s1");
  private static final List<String> ACKNOWLEDGED = new ArrayList<>();

  private static LocalPostgres postgres;
  private static HikariDataSource dataSource;
  private static BalanceSchema schema;

  @BeforeAll
  static void seed() {
    postgres = LocalPostgres.durable();
    dataSource =
        BalanceSchema.pool(
            postgres.url("charging"), postgres.password("charging_owner"), 2, 120, 5_000);
    schema = new BalanceSchema(dataSource);
    schema.create();
    schema.seed(ACCOUNTS);
  }

  @AfterAll
  static void stop() {
    dataSource.close();
    postgres.close();
  }

  @RepeatedTest(3)
  @Order(1)
  void targetRateIsAnsweredInTime(RepetitionInfo run) throws Exception {
    JsonNode result = load("rate-350-run-" + run.getCurrentRepetition(), 350, 60, ACCOUNTS, "PT0S");

    assertThat(result.get("p99.0_ms").asDouble()).isLessThan(60);
    assertThat(result.get("failures").asString()).isEqualTo("{}");
    assertThat(schema.broken()).isEmpty();
  }

  @RepeatedTest(3)
  @Order(2)
  void twiceTheTargetRateDoesNotBuildAQueue(RepetitionInfo run) throws Exception {
    JsonNode result = load("rate-700-run-" + run.getCurrentRepetition(), 700, 60, ACCOUNTS, "PT0S");

    assertThat(result.get("finished_per_second").asInt()).isGreaterThanOrEqualTo(695);
    assertThat(lastTenSeconds(result)).isLessThan(24);
    assertThat(result.get("failures").asString()).isEqualTo("{}");
    assertThat(schema.broken()).isEmpty();
  }

  @RepeatedTest(10)
  @Order(3)
  void nothingAcknowledgedIsLostWhenBothAreKilled(RepetitionInfo round) throws Exception {
    killBoth("kill-round-" + round.getCurrentRepetition());

    assertThat(schema.missing(ACKNOWLEDGED)).isEmpty();
    assertThat(schema.broken()).isEmpty();
  }

  @Test
  @Order(4)
  void clockOfTheCallerChangesNothing() throws Exception {
    JsonNode result = load("caller-5-minutes-ahead", 350, 10, ACCOUNTS, "PT5M");

    assertThat(result.get("failures").asString()).isEqualTo("{}");
    assertThat(schema.broken()).isEmpty();
    assertThat(schema.requestsFromTheFuture()).isZero();
  }

  @Test
  @Order(5)
  void oneAccountForEveryoneIsSlowButRight() throws Exception {
    schema.fillEveryBucket();

    JsonNode result = load("one-account", 0, 30, 1, "PT0S");

    assertThat(result.get("failures").asString()).isEqualTo("{}");
    assertThat(schema.missing(ACKNOWLEDGED)).isEmpty();
    assertThat(schema.broken()).isEmpty();
  }

  @Test
  @Order(6)
  void controlWithoutSynchronousCommitLosesGrants() throws Exception {
    schema.commitWithoutWaiting(true);
    try {
      for (int round = 1; round <= 5 && schema.missing(ACKNOWLEDGED).isEmpty(); round++) {
        killBoth("control-round-" + round);
      }
      assertThat(schema.missing(ACKNOWLEDGED)).isNotEmpty();
    } finally {
      schema.commitWithoutWaiting(false);
    }
  }

  private static void killBoth(String name) throws Exception {
    Path folder = RESULTS.resolve(name);
    try (ContainerJvm client = start(folder, 350, 60, ACCOUNTS, "PT0S")) {
      await().atMost(Duration.ofSeconds(30)).until(() -> Files.exists(folder.resolve("ready.txt")));
      Thread.sleep(ThreadLocalRandom.current().nextLong(1_000, 5_000));
      postgres.kill();
      postgres.startAgain();
      long before = Files.size(folder.resolve("acknowledged.txt"));
      await()
          .atMost(Duration.ofSeconds(30))
          .until(() -> Files.size(folder.resolve("acknowledged.txt")) > before + 10_000);
      Thread.sleep(ThreadLocalRandom.current().nextLong(1_000, 5_000));
      client.kill();
    }
    collect(folder);
  }

  private static JsonNode load(String name, int rate, int seconds, int accounts, String callerAhead)
      throws Exception {
    Path folder = RESULTS.resolve(name);
    String before = Files.readString(Path.of("/proc/loadavg")).strip();
    long exitCode;
    try (ContainerJvm client = start(folder, rate, seconds, accounts, callerAhead)) {
      exitCode = client.exitCodeWithin(Duration.ofSeconds(seconds + 90L));
      Files.writeString(folder.resolve("client.log"), client.log());
    }
    Files.writeString(
        folder.resolve("machine-load.txt"),
        "before " + before + "\nafter " + Files.readString(Path.of("/proc/loadavg")));

    assertThat(exitCode).isZero();
    collect(folder);
    return JsonMapper.shared().readTree(Files.readString(folder.resolve("result.json")));
  }

  private static ContainerJvm start(
      Path folder, int rate, int seconds, int accounts, String callerAhead) throws IOException {
    Files.createDirectories(folder);
    for (String old : List.of("ready.txt", "acknowledged.txt", "result.json")) {
      Files.deleteIfExists(folder.resolve(old));
    }
    return postgres.startBeside(
        LoadClient.class,
        folder,
        Map.of(
            "SPIKE_URL", postgres.urlFromBeside("charging"),
            "SPIKE_PASSWORD", postgres.password("charging_owner")),
        List.of(
            folder.toAbsolutePath().toString(),
            Integer.toString(rate),
            Integer.toString(seconds),
            Integer.toString(accounts),
            callerAhead));
  }

  private static void collect(Path folder) throws IOException {
    String text = Files.readString(folder.resolve("acknowledged.txt"));
    text.substring(0, text.lastIndexOf('\n')).lines().forEach(ACKNOWLEDGED::add);
  }

  private static double lastTenSeconds(JsonNode result) {
    return result
        .get("in_flight_each_second")
        .valueStream()
        .skip(50)
        .mapToInt(JsonNode::asInt)
        .average()
        .orElseThrow();
  }
}
