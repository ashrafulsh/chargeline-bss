package dev.chargeline.charging.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

@Timeout(30)
class NetworkTurnsTest {

  private static final int PORT = 21003;

  private final OncePerRequestFilter filter =
      new NetworkPort()
          .eachPortHasItsPaths(
              new NetworkPort.Settings("127.0.0.1", PORT, "test", 256, 16, Duration.ofMillis(50)),
              JsonMapper.shared(),
              new SimpleMeterRegistry());

  @Test
  void theCallAfterTheLastTurnIsAskedToComeBack() throws Exception {
    CountDownLatch inside = new CountDownLatch(16);
    CountDownLatch end = new CountDownLatch(1);
    FilterChain slow =
        (request, response) -> {
          inside.countDown();
          try {
            end.await();
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
          }
        };
    try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<MockHttpServletResponse>> served = new ArrayList<>();
      for (int call = 0; call < 16; call++) {
        served.add(threads.submit(() -> answer(PORT, NetworkPort.PATHS, slow)));
      }
      assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

      MockHttpServletResponse refused = answer(PORT, NetworkPort.PATHS, slow);
      MockHttpServletResponse console = answer(21002, "/api/", (request, response) -> {});
      end.countDown();

      assertThat(refused.getStatus()).isEqualTo(429);
      assertThat(refused.getContentType()).startsWith("application/problem+json");
      assertThat(refused.getContentAsString()).contains("\"NF_SERVICE_CONGESTION_RISK\"");
      assertThat(console.getStatus()).isEqualTo(200);
      for (var call : served) {
        assertThat(call.get().getStatus()).isEqualTo(200);
      }
    }
  }

  @Test
  void aCallThatFailsGivesItsTurnBack() {
    for (int call = 0; call < 17; call++) {
      try {
        answer(
            PORT,
            NetworkPort.PATHS,
            (request, response) -> {
              throw new IllegalStateException("broken");
            });
      } catch (Exception expected) {
        assertThat(expected).hasMessage("broken");
      }
    }

    assertThat(answered().getStatus()).isEqualTo(200);
  }

  private MockHttpServletResponse answered() {
    try {
      return answer(PORT, NetworkPort.PATHS, (request, response) -> {});
    } catch (Exception failed) {
      throw new IllegalStateException(failed);
    }
  }

  private MockHttpServletResponse answer(int port, String path, FilterChain chain)
      throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
    request.setServletPath(path);
    request.setLocalPort(port);
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(request, response, chain);
    return response;
  }
}
