package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static dev.chargeline.platform.web.IdempotencyIT.refused;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.TenantContext;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.client.EntityExchangeResult;

class EtagIT extends RulesTest {

  @Test
  void theSecondOfTwoEditorsIsRefused() {
    UUID id = TenantContext.call(LARKFIELD, () -> rows.add(fresh()));
    String read =
        call(HttpMethod.GET, "/rules/" + id, token(), "", headers -> {})
            .getResponseHeaders()
            .getETag();

    EntityExchangeResult<String> first = rename(id, read, "first");
    refused(rename(id, read, "second"), 412, "changed-meanwhile");

    assertThat(first.getStatus().value()).isEqualTo(200);
    assertThat(rename(id, first.getResponseHeaders().getETag(), "third").getStatus().value())
        .isEqualTo(200);
  }

  @Test
  void anUpdateThatDoesNotSayWhatItSawIsRefused() {
    UUID id = TenantContext.call(LARKFIELD, () -> rows.add(fresh()));

    refused(rename(id, null, "x"), 428, "if-match-missing");
    for (String unusable :
        new String[] {"*", "0", "W/\"0\"", "\"zero\"", "\"0\", \"1\"", "\"-1\""}) {
      refused(rename(id, unusable, "x"), 412, "changed-meanwhile");
    }
  }

  private EntityExchangeResult<String> rename(UUID id, String match, String name) {
    return call(
        HttpMethod.PATCH,
        "/rules/" + id,
        token(),
        label(name),
        headers -> {
          if (match != null) {
            headers.set("If-Match", match);
          }
        });
  }

  private static String token() {
    return administrator(LARKFIELD, SOMEBODY);
  }
}
