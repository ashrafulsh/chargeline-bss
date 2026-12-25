package dev.chargeline.commerce;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.chargeline.sandbox.domain.Answer;
import dev.chargeline.sandbox.domain.Command;
import dev.chargeline.sandbox.domain.Line;
import dev.chargeline.sandbox.domain.OperatorNetwork;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.function.Function;
import tools.jackson.databind.json.JsonMapper;

final class TestNetwork {

  enum Fate {
    HEARD,
    LOST,
    ANSWER_LOST,
    HELD,
    REFUSED,
    PROFILE_UNKNOWN,
    NUMBER_TAKEN
  }

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final UUID NOBODY = new UUID(0, 0);
  private static final Map<UUID, TestNetwork> OPERATORS = new ConcurrentHashMap<>();
  private static final HttpServer SERVER = started();

  private final OperatorNetwork judge = new OperatorNetwork();
  private final List<Command> received = new ArrayList<>();
  private final List<Command> held = new ArrayList<>();
  private Function<Command, Fate> fate = this::byNumber;
  private boolean silent;

  private TestNetwork() {}

  static String address() {
    return "http://127.0.0.1:" + SERVER.getAddress().getPort();
  }

  static TestNetwork of(UUID operator) {
    return OPERATORS.computeIfAbsent(operator, id -> new TestNetwork());
  }

  synchronized void decides(Function<Command, Fate> next) {
    fate = next;
  }

  synchronized void isLikeTheSandbox() {
    fate = this::byNumber;
  }

  synchronized void isSilent(boolean now) {
    silent = now;
  }

  synchronized List<Command> received() {
    return List.copyOf(received);
  }

  synchronized List<String> kinds() {
    return received.stream().map(command -> command.kind().name()).toList();
  }

  synchronized Optional<Line> line(String lineRef) {
    return judge.line(UUID.fromString(lineRef));
  }

  synchronized List<Line> active() {
    return judge.lines(NOBODY, 1000).stream()
        .filter(line -> line.state() == Line.State.ACTIVE)
        .toList();
  }

  synchronized Optional<Answer> answerTo(String command) {
    return judge.answerTo(command);
  }

  synchronized int held() {
    return held.size();
  }

  synchronized Optional<Line> known(String lineRef) {
    return line(lineRef).filter(line -> line.state() == Line.State.ACTIVE);
  }

  synchronized List<Answer> release() {
    List<Answer> answers = held.stream().map(this::judged).toList();
    held.clear();
    return answers;
  }

  private Fate byNumber(Command command) {
    String number =
        command.msisdn() != null
            ? command.msisdn()
            : judge.line(command.lineRef()).map(Line::msisdn).orElse("");
    if (number.endsWith("97")) {
      return Fate.ANSWER_LOST;
    }
    long before =
        received.stream().filter(known -> known.commandId().equals(command.commandId())).count();
    return number.endsWith("98") && before <= 2 ? Fate.LOST : Fate.HEARD;
  }

  private Answer judged(Command command) {
    return judge.judge(command, CatalogTest.clock().instant()).answer();
  }

  private Answer refused(Command command, String code) {
    Line before =
        judge
            .line(command.lineRef())
            .orElse(
                new Line(
                    command.lineRef(),
                    Line.State.INACTIVE,
                    null,
                    null,
                    null,
                    null,
                    Command.Barred.NONE,
                    0));
    Answer answer =
        new Answer(command.commandId(), code, before.barred(), CatalogTest.clock().instant());
    judge.remember(
        new OperatorNetwork.Judged(
            command,
            answer,
            new Line(
                before.lineRef(),
                before.state(),
                before.supi(),
                before.msisdn(),
                before.accessRef(),
                before.profile(),
                before.barred(),
                command.lineSeq())));
    return answer;
  }

  private static void tell(HttpExchange exchange, Answer answer) throws IOException {
    answer(
        exchange, answer.isDone() ? 200 : answer.code().equals(Answer.PROFILE) ? 422 : 409, answer);
  }

  private synchronized void command(HttpExchange exchange) throws IOException {
    Command command = JSON.readValue(exchange.getRequestBody().readAllBytes(), Command.class);
    received.add(command);
    if (silent) {
      answer(exchange, 503, null);
      return;
    }
    Fate decided =
        judge.answerTo(command.commandId()).isPresent() ? Fate.HEARD : fate.apply(command);
    switch (decided) {
      case HEARD -> tell(exchange, judged(command));
      case REFUSED -> tell(exchange, refused(command, Answer.LINE));
      case NUMBER_TAKEN -> tell(exchange, refused(command, Answer.NUMBER));
      case PROFILE_UNKNOWN -> tell(exchange, refused(command, Answer.PROFILE));
      case LOST -> answer(exchange, 504, null);
      case ANSWER_LOST -> {
        judged(command);
        answer(exchange, 504, null);
      }
      case HELD -> {
        held.add(command);
        answer(exchange, 504, null);
      }
    }
  }

  private synchronized void question(HttpExchange exchange, String id) throws IOException {
    Optional<Answer> known = judge.answerTo(id);
    answer(exchange, silent ? 503 : known.isPresent() ? 200 : 404, known.orElse(null));
  }

  private static void answer(HttpExchange exchange, int status, Object body) throws IOException {
    byte[] content = body == null ? new byte[0] : JSON.writeValueAsBytes(body);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, content.length == 0 ? -1 : content.length);
    exchange.getResponseBody().write(content);
    exchange.close();
  }

  private static HttpServer started() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext(
          "/network/",
          exchange -> {
            String[] path = exchange.getRequestURI().getPath().split("/", 5);
            TestNetwork network = of(UUID.fromString(path[2]));
            if (exchange.getRequestMethod().equals("POST")) {
              network.command(exchange);
            } else {
              network.question(exchange, path[4]);
            }
          });
      server.start();
      return server;
    } catch (IOException failed) {
      throw new UncheckedIOException(failed);
    }
  }
}
