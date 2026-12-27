package dev.chargeline.commerce;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.chargeline.sandbox.application.Messages;
import dev.chargeline.sandbox.application.Messages.Answer;
import dev.chargeline.sandbox.application.Messages.Delivered;
import dev.chargeline.sandbox.application.Messages.Letter;
import dev.chargeline.sandbox.application.Messages.Verdict;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import tools.jackson.databind.json.JsonMapper;

final class TestMessages {

  static final String ANSWER_LOST = "answer-lost@example.com";
  static final String LOGIN_REFUSED = "login-refused@example.com";

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final Messages INBOX = new Messages();
  private static final HttpServer SERVER = started();

  private TestMessages() {}

  static String address() {
    return "http://127.0.0.1:" + SERVER.getAddress().getPort();
  }

  static List<Letter> to(String address) {
    return INBOX.newestFirst(20_000).stream()
        .map(Delivered::letter)
        .filter(letter -> letter.to().equals(address))
        .toList()
        .reversed();
  }

  private static void take(HttpExchange exchange) throws IOException {
    Letter letter = JSON.readValue(exchange.getRequestBody().readAllBytes(), Letter.class);
    Answer answer = INBOX.deliver(letter);
    if (letter.to().equals(LOGIN_REFUSED)) {
      exchange.sendResponseHeaders(401, -1);
    } else if (letter.to().equals(ANSWER_LOST)) {
      exchange.sendResponseHeaders(504, -1);
    } else if (answer.verdict() == Verdict.DELIVERED) {
      byte[] body = JSON.writeValueAsBytes(Map.of("reference", answer.reference()));
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
    } else {
      exchange.sendResponseHeaders(answer.verdict() == Verdict.REFUSED ? 422 : 503, -1);
    }
    exchange.close();
  }

  private static HttpServer started() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext("/messages", TestMessages::take);
      server.start();
      return server;
    } catch (IOException failed) {
      throw new UncheckedIOException(failed);
    }
  }
}
