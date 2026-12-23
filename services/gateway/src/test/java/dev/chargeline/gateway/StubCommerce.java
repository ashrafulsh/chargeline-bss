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
import java.util.concurrent.atomic.AtomicInteger;

final class StubCommerce {

  private static final List<Headers> REQUESTS = new CopyOnWriteArrayList<>();
  private static final AtomicInteger TENANT_CALLS = new AtomicInteger();
  private static final HttpServer SERVER = start();

  private static volatile int tenantStatus = 200;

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
      server.createContext("/api/commerce/v1/tenant", StubCommerce::tenant);
      server.createContext("/api/commerce/hangs-up", HttpExchange::close);
      server.createContext("/api/commerce/breaks-off", StubCommerce::half);
      server.createContext("/api/commerce/never-answers", exchange -> {});
      server.start();
      return server;
    } catch (IOException noPort) {
      throw new UncheckedIOException(noPort);
    }
  }

  static void tenantAnswers(int status) {
    tenantStatus = status;
  }

  static int tenantCalls() {
    return TENANT_CALLS.get();
  }

  private static void tenant(HttpExchange exchange) throws IOException {
    TENANT_CALLS.incrementAndGet();
    byte[] answer =
        """
        {"slug":"larkfield","name":"Larkfield Mobile","currency":"EUR","zone":"Europe/Berlin"}
        """
            .getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(tenantStatus, answer.length);
    exchange.getResponseBody().write(answer);
    exchange.close();
  }

  private static void half(HttpExchange exchange) throws IOException {
    exchange.getResponseHeaders().add("Content-Type", "text/csv");
    exchange.sendResponseHeaders(200, 0);
    exchange.getResponseBody().write("row\r\n".repeat(50_000).getBytes(UTF_8));
    exchange.getResponseBody().flush();
    throw new IOException("stops here");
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
