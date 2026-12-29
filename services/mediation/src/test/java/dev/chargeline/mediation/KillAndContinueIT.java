package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.mediation.application.FileList.UsageFile;
import dev.chargeline.platform.test.ChildJvm;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;

@Tag("undisturbed")
class KillAndContinueIT extends MediationTest {

  private static final int CHUNKS = 20;
  private static final int AT_ONCE = 3;
  private static final int LAST_WORDS = 8000;

  private record Round(UUID file, int chunk, boolean commits, Process child, Path log) {}

  @Autowired private ConfigurableEnvironment settings;

  @Autowired private Map<String, SmartLifecycle> lifecycles;

  private final List<Process> children = new ArrayList<>();

  @BeforeEach
  void nobodyReadsFilesHere() {
    lifecycles.get("jobWorkers").stop();
  }

  @AfterEach
  void theChildrenEnd() {
    children.forEach(child -> child.destroyForcibly().onExit().join());
    lifecycles.get("jobWorkers").start();
  }

  @Test
  void everyRecordCountsOnceWhereverTheServiceDies() throws Exception {
    line(NUMBER);
    long seed = System.nanoTime();
    Random random = new Random(seed);
    List<UUID> files = new ArrayList<>();
    for (int no = 1; no <= 5; no++) {
      files.add(accepted(upload(file(no).bytes())));
    }

    for (int from = 0; from < files.size(); from += AT_ONCE) {
      List<Round> rounds = new ArrayList<>();
      for (UUID file : files.subList(from, Math.min(files.size(), from + AT_ONCE))) {
        rounds.add(round(file, 1 + random.nextInt(CHUNKS), random.nextBoolean()));
      }
      for (Round round : rounds) {
        assertThat(round.child().waitFor(2, TimeUnit.MINUTES)).isTrue();
        assertThat(round.child().exitValue())
            .as(() -> "seed " + seed + "\n" + said(round.log()))
            .isEqualTo(DyingMediation.DIED);
        assertThat(read(round.file()).received())
            .as("seed %d, chunk %d", seed, round.chunk())
            .isEqualTo(1000L * (round.commits() ? round.chunk() : round.chunk() - 1));
      }
    }
    lifecycles.get("jobWorkers").start();

    for (UUID file : files) {
      UsageFile done = finished(file);
      assertThat(counts(done)).as("seed %d", seed).containsExactly(20_000L, 20_000L, 0L, 0L, 0L);
    }
    assertThat(count("select count(*) from usage_record")).isEqualTo(100_000);
    assertThat(
            owner()
                .queryForObject(
                    """
                    select count(*) || ' ' || count(distinct payload ->> 'usageKey')
                      from outbox_event where tenant_id = ? and type = 'usage.normalized'
                    """,
                    String.class,
                    operator))
        .isEqualTo("100000 100000");
    everythingAddsUp();
  }

  private static UsageFileText file(int sequence) {
    UsageFileText text = new UsageFileText(SOURCE, sequence);
    for (int no = 0; no < CHUNKS * 1000; no++) {
      text.with("rec-" + sequence + "-" + no, NUMBER, 100);
    }
    return text;
  }

  private Round round(UUID file, int chunk, boolean commits) throws IOException {
    Map<String, String> environment = new HashMap<>();
    for (String name : List.of("test", "Dynamic Test Properties")) {
      if (settings.getPropertySources().get(name) instanceof EnumerablePropertySource<?> source) {
        for (String key : source.getPropertyNames()) {
          environment.put(key, String.valueOf(source.getProperty(key)));
        }
      }
    }
    environment.put(DyingMediation.CHUNK, Integer.toString(chunk));
    environment.put(DyingMediation.AFTER_THE_COMMIT, Boolean.toString(commits));
    environment.put(DyingMediation.OPERATOR, operator.toString());
    environment.put(DyingMediation.FILE, file.toString());
    environment.put(DyingMediation.NOW, NOW);
    environment.put("RABBITMQ_ADDRESS", "127.0.0.1:1");
    List<String> arguments = new ArrayList<>();
    environment.forEach(
        (key, value) -> {
          if (key.contains(".")) {
            arguments.add("--" + key + "=" + value);
          }
        });
    environment.keySet().removeIf(key -> key.contains("."));
    arguments.add("--server.port=0");
    arguments.add("--chargeline.mediation.volume=" + Path.of("target", "volume").toAbsolutePath());
    Path log = Path.of("target", "killed", file + ".log");
    Process child = ChildJvm.start(DyingMediation.class, log, environment, arguments);
    children.add(child);
    return new Round(file, chunk, commits, child, log);
  }

  private static String said(Path log) {
    try {
      String text = Files.readString(log);
      return text.substring(Math.max(0, text.length() - LAST_WORDS));
    } catch (IOException unreadable) {
      return unreadable.toString();
    }
  }
}
