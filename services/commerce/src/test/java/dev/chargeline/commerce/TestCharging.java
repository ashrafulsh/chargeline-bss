package dev.chargeline.commerce;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class TestCharging {

  enum Fate {
    HEARD,
    LOST,
    ANSWER_LOST,
    TOO_POOR,
    BUSY,
    NOT_ARRIVED,
    LOCKED_OUT
  }

  record Call(String item, boolean back, JsonNode body) {}

  static final String SECRET = "the secret of the ordering service";

  private static final String LOGIN = "/login";
  private static final String TOKEN = "a-token-of-the-ordering-service";
  private static final String PAID = "PAID";
  private static final String CANCELLED = "CANCELLED";
  private static final JsonMapper JSON = JsonMapper.shared();
  private static final Map<UUID, TestCharging> OPERATORS = new ConcurrentHashMap<>();
  private static final HttpServer SERVER = started();

  private final List<Call> received = new ArrayList<>();
  private final Map<String, String> purchases = new HashMap<>();
  private volatile Function<Call, Fate> fate = call -> Fate.HEARD;

  private TestCharging() {}

  static String address() {
    return "http://127.0.0.1:" + SERVER.getAddress().getPort();
  }

  static String login() {
    return address() + LOGIN;
  }

  static TestCharging of(UUID operator) {
    return OPERATORS.computeIfAbsent(operator, id -> new TestCharging());
  }

  void decides(Function<Call, Fate> next) {
    fate = next;
  }

  void hearsEverything() {
    fate = call -> Fate.HEARD;
  }

  synchronized List<Call> received() {
    return List.copyOf(received);
  }

  synchronized List<String> paid() {
    return purchases.entrySet().stream()
        .filter(purchase -> purchase.getValue().equals(PAID))
        .map(Map.Entry::getKey)
        .sorted()
        .toList();
  }

  private void called(HttpExchange exchange, Call call) throws IOException {
    synchronized (this) {
      received.add(call);
    }
    switch (fate.apply(call)) {
      case HEARD -> judged(exchange, call);
      case ANSWER_LOST -> {
        done(call);
        answer(exchange, 504, null);
      }
      case LOST -> answer(exchange, 504, null);
      case TOO_POOR -> problem(exchange, 409, "wallet.insufficient");
      case BUSY -> problem(exchange, 409, "changing-now");
      case NOT_ARRIVED -> problem(exchange, 503, "not-arrived-yet");
      case LOCKED_OUT -> problem(exchange, 403, "service.not-allowed");
    }
  }

  private void judged(HttpExchange exchange, Call call) throws IOException {
    String now = done(call);
    if (!call.back() && now.equals(CANCELLED)) {
      problem(exchange, 409, "purchase.cancelled");
    } else {
      answer(exchange, call.back() ? 200 : 201, Map.of("orderItemId", call.item(), "state", now));
    }
  }

  private synchronized String done(Call call) {
    if (call.back()) {
      purchases.put(call.item(), CANCELLED);
    } else {
      purchases.putIfAbsent(call.item(), PAID);
    }
    return purchases.get(call.item());
  }

  private static void login(HttpExchange exchange) throws IOException {
    String known =
        "Basic "
            + Base64.getEncoder()
                .encodeToString(
                    ("chargeline-commerce:" + URLEncoder.encode(SECRET, StandardCharsets.UTF_8))
                        .getBytes(StandardCharsets.UTF_8));
    if (known.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
      answer(
          exchange,
          200,
          Map.of("access_token", TOKEN, "token_type", "Bearer", "expires_in", 86_400));
    } else {
      answer(exchange, 401, Map.of("error", "invalid_client"));
    }
  }

  private static void purchase(HttpExchange exchange) throws IOException {
    if (!("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
      answer(exchange, 401, null);
      return;
    }
    String[] path = exchange.getRequestURI().getPath().split("/");
    JsonNode body = JSON.readTree(exchange.getRequestBody().readAllBytes());
    boolean back = path.length == 6;
    of(UUID.fromString(path[2]))
        .called(
            exchange, new Call(back ? path[4] : body.get("orderItemId").asString(), back, body));
  }

  private static void problem(HttpExchange exchange, int status, String code) throws IOException {
    answer(exchange, status, Map.of("type", "urn:chargeline:problem:" + code, "status", status));
  }

  private static void answer(HttpExchange exchange, int status, Object body) throws IOException {
    byte[] content = body == null ? new byte[0] : JSON.writeValueAsBytes(body);
    exchange
        .getResponseHeaders()
        .add("Content-Type", status >= 400 ? "application/problem+json" : "application/json");
    exchange.sendResponseHeaders(status, content.length == 0 ? -1 : content.length);
    exchange.getResponseBody().write(content);
    exchange.close();
  }

  private static HttpServer started() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext("/internal/", TestCharging::purchase);
      server.createContext(LOGIN, TestCharging::login);
      server.start();
      return server;
    } catch (IOException failed) {
      throw new UncheckedIOException(failed);
    }
  }
}
