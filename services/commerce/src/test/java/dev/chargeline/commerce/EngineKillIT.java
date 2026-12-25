package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.commerce.TestNetwork.Fate;
import dev.chargeline.platform.test.ChildJvm;
import dev.chargeline.sandbox.domain.Command;
import dev.chargeline.sandbox.domain.Command.Kind;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;

@Tag("long")
class EngineKillIT extends DrivenCase {

  private static final Path LOG = Path.of("target", "engine-kill", "child.log");

  @Autowired private ConfigurableEnvironment settings;

  private Process child;

  @AfterEach
  void theLastChildEnds() {
    kill();
  }

  @Test
  void anOrderEndsRightWhereverItsServiceIsKilled() {
    start();
    Answer first = ordered(newLineOf(field20));
    await()
        .atMost(Duration.ofSeconds(90))
        .pollInterval(Duration.ofMillis(5))
        .until(
            () ->
                count(
                        "select count(*) from order_task where state = 'DONE' and order_id = ?::uuid",
                        first.id())
                    > 0);
    kill();
    start();
    ends(first, "COMPLETED");

    ends(killedOn(Fate.LOST), "COMPLETED");
    ends(killedOn(Fate.ANSWER_LOST), "COMPLETED");
    ends(killedOn(Fate.HEARD), "COMPLETED");

    AtomicBoolean isKilled = new AtomicBoolean();
    network.decides(
        command -> {
          if (command.kind() == Kind.ACTIVATE) {
            return Fate.LOST;
          }
          if (isKilled.compareAndSet(false, true)) {
            kill();
          }
          return Fate.ANSWER_LOST;
        });
    int before = network.received().size();
    Answer cancelled = ordered(newLineOf(field20));
    await().atMost(Duration.ofSeconds(30)).until(() -> network.received().size() > before);
    assertThat(cancel(cancelled).status()).isEqualTo(202);
    await().atMost(Duration.ofSeconds(60)).untilTrue(isKilled);
    network.isLikeTheSandbox();
    start();
    ends(cancelled, "CANCELLED");

    assertThat(network.active()).hasSize(4);
    assertThat(count("select count(*) from subscription where state = 'ACTIVE'")).isEqualTo(4);
    assertThat(count("select count(*) from msisdn where state = 'ASSIGNED'")).isEqualTo(4);
    assertThat(count("select count(*) from fallout_case")).isZero();
    Map<String, List<Command>> sent = new HashMap<>();
    network
        .received()
        .forEach(
            command ->
                sent.merge(
                    command.commandId(),
                    List.of(command),
                    (known, again) -> {
                      assertThat(again).isEqualTo(known);
                      return known;
                    }));
  }

  private Answer killedOn(Fate fate) {
    AtomicBoolean isKilled = new AtomicBoolean();
    network.decides(
        command -> {
          if (isKilled.compareAndSet(false, true)) {
            if (fate == Fate.HEARD) {
              Thread.startVirtualThread(this::kill);
            } else {
              kill();
            }
          }
          return fate;
        });
    Answer order = ordered(newLineOf(field20));
    await().atMost(Duration.ofSeconds(60)).until(() -> !child.isAlive());
    network.isLikeTheSandbox();
    start();
    return order;
  }

  private void ends(Answer order, String state) {
    await()
        .atMost(Duration.ofSeconds(90))
        .untilAsserted(() -> assertThat(orderState(order)).isEqualTo(state));
  }

  private void kill() {
    if (child != null) {
      child.destroyForcibly();
      child.onExit().join();
    }
  }

  private void start() {
    Map<String, String> environment = new HashMap<>();
    settings.getPropertySources().stream()
        .filter(source -> source.getName().equals("test"))
        .map(EnumerablePropertySource.class::cast)
        .forEach(
            source ->
                List.of(source.getPropertyNames())
                    .forEach(
                        name -> environment.put(name, String.valueOf(source.getProperty(name)))));
    assertThat(environment).containsKey("POSTGRES_ADDRESS");
    environment.put(EngineChild.NOW, clock().instant().toString());
    try {
      child =
          ChildJvm.start(
              EngineChild.class,
              LOG,
              environment,
              List.of(
                  "--server.port=0",
                  "--chargeline.commerce.network=" + TestNetwork.address(),
                  "--chargeline.commerce.engine-pause=50ms"));
    } catch (IOException failed) {
      throw new UncheckedIOException(failed);
    }
  }
}
