package dev.chargeline.sandbox.application;

import dev.chargeline.sandbox.domain.Answer;
import dev.chargeline.sandbox.domain.Command;
import dev.chargeline.sandbox.domain.Line;
import dev.chargeline.sandbox.domain.OperatorNetwork;
import dev.chargeline.sandbox.domain.OperatorNetwork.Judged;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class Networks {

  private static final class Operator {
    private final OperatorNetwork network = new OperatorNetwork();
    private final Map<String, Integer> unheard = new HashMap<>();
  }

  private static final Logger LOG = LoggerFactory.getLogger(Networks.class);
  private static final String ANSWER_IS_LOST = "97";
  private static final String SLOW_TWICE = "98";
  private static final int TWICE = 2;

  private final Map<UUID, Operator> operators = new ConcurrentHashMap<>();
  private final Path folder;
  private final Duration silence;
  private final JsonMapper json;
  private final Clock clock = Clock.systemUTC();

  Networks(
      @Value("${chargeline.sandbox.data}") Path folder,
      @Value("${chargeline.sandbox.silence}") Duration silence,
      JsonMapper json) {
    this.folder = folder;
    this.silence = silence;
    this.json = json;
  }

  public Answer send(UUID tenant, Command command) {
    Operator operator = operatorOf(tenant);
    Optional<Answer> heard = heard(tenant, operator, command);
    return heard.orElseThrow(this::afterSilence);
  }

  private Optional<Answer> heard(UUID tenant, Operator operator, Command command) {
    synchronized (operator) {
      OperatorNetwork network = operator.network;
      boolean repeated = network.answerTo(command.commandId()).isPresent();
      String number = numberOf(network, command);
      if (!repeated
          && number.endsWith(SLOW_TWICE)
          && operator.unheard.merge(command.commandId(), 1, Integer::sum) <= TWICE) {
        return Optional.empty();
      }
      Judged judged = network.judge(command, clock.instant());
      if (!repeated) {
        operator.unheard.remove(command.commandId());
        writeDown(tenant, judged);
      }
      return !repeated && number.endsWith(ANSWER_IS_LOST)
          ? Optional.empty()
          : Optional.of(judged.answer());
    }
  }

  public Optional<Answer> answerTo(UUID tenant, String commandId) {
    Operator operator = operatorOf(tenant);
    synchronized (operator) {
      return operator.network.answerTo(commandId);
    }
  }

  public Optional<Line> line(UUID tenant, UUID lineRef) {
    Operator operator = operatorOf(tenant);
    synchronized (operator) {
      return operator.network.line(lineRef);
    }
  }

  public List<Line> lines(UUID tenant, UUID after, int size) {
    Operator operator = operatorOf(tenant);
    synchronized (operator) {
      return operator.network.lines(after, size);
    }
  }

  private NoAnswerInTime afterSilence() {
    try {
      Thread.sleep(silence);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
    return new NoAnswerInTime();
  }

  private static String numberOf(OperatorNetwork network, Command command) {
    if (command.msisdn() != null) {
      return command.msisdn();
    }
    return network.line(command.lineRef()).map(Line::msisdn).orElse("");
  }

  private Operator operatorOf(UUID tenant) {
    return operators.computeIfAbsent(tenant, this::read);
  }

  private Operator read(UUID tenant) {
    Operator operator = new Operator();
    Path file = fileOf(tenant);
    if (Files.exists(file)) {
      try {
        Files.readAllLines(file).stream()
            .filter(line -> !line.isBlank())
            .forEach(line -> remember(operator, line));
      } catch (IOException unreadable) {
        throw new UncheckedIOException(unreadable);
      }
    }
    return operator;
  }

  private void remember(Operator operator, String line) {
    try {
      operator.network.remember(json.readValue(line, Judged.class));
    } catch (JacksonException torn) {
      LOG.warn(
          "A command that was cut off while it was written is left out: {}", torn.getMessage());
    }
  }

  private void writeDown(UUID tenant, Judged judged) {
    try {
      Files.createDirectories(folder);
      Files.writeString(
          fileOf(tenant),
          "\n" + json.writeValueAsString(judged),
          StandardCharsets.UTF_8,
          StandardOpenOption.CREATE,
          StandardOpenOption.APPEND);
    } catch (IOException full) {
      throw new UncheckedIOException(full);
    }
  }

  private Path fileOf(UUID tenant) {
    return folder.resolve("network-" + tenant + ".jsonl");
  }
}
