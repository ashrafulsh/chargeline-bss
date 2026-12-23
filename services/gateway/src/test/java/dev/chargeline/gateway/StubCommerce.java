package dev.chargeline.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

final class StubCommerce {

  private static final List<Headers> REQUESTS = new CopyOnWriteArrayList<>();
  private static final HttpServer SERVER = start();

  private StubCommerce() {}

  static String address() {
    return "127.0.0.1:" + SERVER.getAddress().getPort();
  }

  static int requests() {
    return REQUESTS.size();
  }

  static Headers lastRequest() {
    return REQUESTS.getLast();
  }

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext("/", StubCommerce::echo);
      server.createContext("/api/commerce/hangs-up", HttpExchange::close);
      server.createContext("/api/commerce/never-answers", exchange -> {});
      server.start();
      return server;
    } catch (IOException noPort) {
      throw new UncheckedIOException(noPort);
    }
  }

  private static void echo(HttpExchange exchange) throws IOException {
    REQUESTS.add(exchange.getRequestHeaders());
    String request = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
    byte[] answer =
        (exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + request)
            .getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "text/plain");
    exchange.sendResponseHeaders(201, answer.length);
    exchange.getResponseBody().write(answer);
    exchange.close();
  }
}
