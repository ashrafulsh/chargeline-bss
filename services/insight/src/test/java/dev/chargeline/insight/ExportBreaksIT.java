package dev.chargeline.insight;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNotNull;
import static org.mockito.Mockito.doThrow;

import dev.chargeline.insight.application.Trail;
import dev.chargeline.platform.test.LocalServices;
import java.io.EOFException;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.CannotCreateTransactionException;

class ExportBreaksIT extends InsightTest {

  @MockitoSpyBean private Trail trail;

  @Test
  void aTableThatStopsHalfwayIsNotACompleteDownload() {
    keep(operator, Chains.of(operator, "commerce", 250));
    doThrow(new CannotCreateTransactionException("gone", new EOFException()))
        .when(trail)
        .export(any(), isNotNull(), anyInt());
    String token = LocalServices.identity().staff(operator, "auditor");

    assertThatThrownBy(
            () ->
                client
                    .get()
                    .uri("/api/insight/v1/audit/export")
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectBody(String.class)
                    .returnResult())
        .hasMessageContaining("IOException");
  }
}
