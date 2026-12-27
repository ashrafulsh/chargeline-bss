package dev.chargeline.charging.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.chargeline.charging.application.NotifyCalls.Refused;
import dev.chargeline.charging.application.NotifyCalls.Unheard;
import dev.chargeline.charging.domain.Notice.Kind;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NotifySsrfIT {

  private static final class ChangingName implements DnsResolver {
    private final Queue<String> answers;
    private final AtomicInteger asked = new AtomicInteger();

    private ChangingName(String... answers) {
      this.answers = new ArrayDeque<>(List.of(answers));
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
      asked.incrementAndGet();
      return InetAddress.getAllByName(answers.size() > 1 ? answers.remove() : answers.element());
    }

    @Override
    public String resolveCanonicalHostname(String host) {
      return host;
    }
  }

  private final List<String> heard = new CopyOnWriteArrayList<>();
  private final List<String> trapped = new CopyOnWriteArrayList<>();
  private HttpServer receiver;
  private HttpServer trap;
  private int port;

  @BeforeEach
  void twoServersOnOnePort() throws IOException {
    receiver = server("127.0.0.1", 0, heard);
    port = receiver.getAddress().getPort();
    trap = server("127.0.0.2", port, trapped);
  }

  @AfterEach
  void theyStop() {
    receiver.stop(0);
    trap.stop(0);
  }

  @Test
  void anAllowedReceiverHearsTheNotice() {
    int status =
        client(new ChangingName("127.0.0.1"), "smf.example").tell(at("/ok"), Kind.ABORT_CHARGING);

    assertThat(status).isEqualTo(204);
    assertThat(heard).containsExactly("POST /ok {\"notificationType\":\"ABORT_CHARGING\"}");
  }

  @Test
  void aNameThatLeadsInsideIsRefused() {
    refuses(client(new ChangingName("127.0.0.2")), at("/ok"));
  }

  @Test
  void theAllowListNamesHostAndPort() {
    refuses(
        new NotifyClient(
            tls(), Set.of("smf.example:1", "other:" + port), new ChangingName("127.0.0.2")),
        at("/ok"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"169.254.169.254", "0.0.0.0"})
  void theAddressOfTheMachineItselfIsRefusedAlsoWhenTheNameIsAllowed(String address) {
    refuses(client(new ChangingName(address), "smf.example"), at("/ok"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"127.0.0.2", "169.254.169.254", "[::1]", "[::ffff:127.0.0.2]", "localhost"})
  void anAddressInsteadOfANameIsCheckedToo(String host) {
    refuses(
        client(SystemDefaultDnsResolver.INSTANCE),
        URI.create("http://" + host + ":" + port + "/ok"));
  }

  @Test
  void theCallGoesToTheAddressThatWasChecked() {
    ChangingName name = new ChangingName("127.0.0.1", "127.0.0.2");

    client(name, "smf.example").tell(at("/ok"), Kind.REAUTHORIZATION);

    assertThat(heard).hasSize(1);
    assertThat(trapped).isEmpty();
    assertThat(name.asked).hasValue(1);
  }

  @Test
  void aNameThatTurnsInwardsAfterTheCheckReachesNothing() {
    ChangingName name = new ChangingName("192.0.2.1", "127.0.0.2");

    assertThatThrownBy(() -> client(name).tell(at("/ok"), Kind.REAUTHORIZATION))
        .isInstanceOf(Unheard.class);

    assertThat(name.asked).hasValue(1);
    assertThat(trapped).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/to-the-cloud", "/to-the-trap"})
  void aRedirectIsNotFollowed(String path) {
    assertThatThrownBy(
            () ->
                client(new ChangingName("127.0.0.1"), "smf.example")
                    .tell(at(path), Kind.REAUTHORIZATION))
        .isInstanceOf(Refused.class);

    assertThat(heard).hasSize(1);
    assertThat(trapped).isEmpty();
  }

  @Test
  void anAnswerThatNeverEndsIsCutOff() throws IOException {
    try (ServerSocket dripping = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
      Thread.ofVirtual().start(() -> drip(dripping));
      NotifyClient client =
          new NotifyClient(
              tls(),
              Set.of("smf.example:" + dripping.getLocalPort()),
              new ChangingName("127.0.0.1"));
      URI address = URI.create("http://smf.example:" + dripping.getLocalPort() + "/ok");
      long start = System.nanoTime();

      assertThatThrownBy(() -> client.tell(address, Kind.REAUTHORIZATION))
          .isInstanceOf(Unheard.class);

      assertThat(Duration.ofNanos(System.nanoTime() - start))
          .isBetween(Duration.ofSeconds(9), Duration.ofSeconds(13));
    }
  }

  private void refuses(NotifyClient client, URI address) {
    assertThatThrownBy(() -> client.tell(address, Kind.REAUTHORIZATION))
        .isInstanceOf(Refused.class);
    assertThat(heard).isEmpty();
    assertThat(trapped).isEmpty();
  }

  private NotifyClient client(DnsResolver names, String... allowed) {
    return new NotifyClient(
        tls(),
        Set.of(List.of(allowed).stream().map(host -> host + ":" + port).toArray(String[]::new)),
        names);
  }

  private URI at(String path) {
    return URI.create("http://smf.example:" + port + path);
  }

  private static SSLContext tls() {
    try {
      return SSLContext.getDefault();
    } catch (java.security.NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private static void drip(ServerSocket dripping) {
    try (var caller = dripping.accept()) {
      caller.getOutputStream().write("HTTP/1.1 200 OK\r\nX: ".getBytes(StandardCharsets.UTF_8));
      while (true) {
        caller.getOutputStream().write('x');
        Thread.sleep(500);
      }
    } catch (IOException | InterruptedException gone) {
      Thread.currentThread().interrupt();
    }
  }

  private HttpServer server(String address, int port, List<String> calls) throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress(address, port), 0);
    server.createContext(
        "/",
        call -> {
          String path = call.getRequestURI().getPath();
          calls.add(
              call.getRequestMethod()
                  + " "
                  + path
                  + " "
                  + new String(call.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          if (path.startsWith("/to-")) {
            call.getResponseHeaders()
                .add(
                    "Location",
                    path.equals("/to-the-cloud")
                        ? "http://169.254.169.254/latest/meta-data"
                        : "http://127.0.0.2:" + this.port + "/ok");
          }
          call.sendResponseHeaders(path.startsWith("/to-") ? 307 : 204, -1);
          call.close();
        });
    server.start();
    return server;
  }
}
