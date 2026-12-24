package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static dev.chargeline.platform.test.TestIdentity.QUILLON;
import static dev.chargeline.platform.web.IdempotencyIT.refused;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CursorIT extends RulesTest {

  private final String prefix = fresh();

  @Test
  void thePagesBringEveryRowOnce() {
    fill(60);
    List<String> seen = new ArrayList<>();
    String after = null;
    int pages = 0;
    do {
      JsonNode page = page(LARKFIELD, prefix, null, after);
      page.get("items").forEach(item -> seen.add(item.get("label").asString()));
      after = page.path("next").asString(null);
      pages++;
    } while (after != null);

    assertThat(pages).isEqualTo(3);
    assertThat(seen).hasSize(60).isSorted().doesNotHaveDuplicates();
  }

  @Test
  void aCursorThatWasChangedOrBelongsElsewhereIsRefused() {
    fill(3);
    String cursor = page(LARKFIELD, prefix, 2, null).get("next").asString();

    for (int at : new int[] {0, cursor.length() / 2, cursor.length() - 2}) {
      char other = cursor.charAt(at) == 'A' ? 'B' : 'A';
      String changed = cursor.substring(0, at) + other + cursor.substring(at + 1);
      refused(list(LARKFIELD, prefix, "2", changed), 400, "cursor-invalid");
    }
    refused(list(LARKFIELD, prefix, "2", "%25"), 400, "cursor-invalid");
    refused(list(LARKFIELD, fresh(), "2", cursor), 400, "cursor-invalid");
    refused(list(QUILLON, prefix, "2", cursor), 400, "cursor-invalid");
  }

  @Test
  void aPageHasOneToAHundredRows() {
    fill(1);
    refused(list(LARKFIELD, prefix, "0", null), 400, "limit-invalid");
    refused(list(LARKFIELD, prefix, "101", null), 400, "limit-invalid");
    assertThat(list(LARKFIELD, prefix, "100", null).getStatus().value()).isEqualTo(200);
  }

  @Test
  void anEmptyOrPaddedNumberIsNotTheUsualSize() {
    for (String limit : new String[] {"", "%20", "%205"}) {
      assertThat(list(LARKFIELD, prefix, limit, null).getStatus().value()).as(limit).isEqualTo(400);
    }
  }

  private void fill(int count) {
    TenantContext.call(
        LARKFIELD,
        () ->
            IntStream.range(0, count)
                .mapToObj(number -> rows.add(prefix + "-%03d".formatted(number)))
                .toList());
  }

  private JsonNode page(UUID tenant, String from, Integer limit, String after) {
    EntityExchangeResult<String> answer =
        list(tenant, from, limit == null ? null : limit.toString(), after);
    assertThat(answer.getStatus().value()).isEqualTo(200);
    return JsonMapper.shared().readTree(answer.getResponseBody());
  }

  private EntityExchangeResult<String> list(UUID tenant, String from, String limit, String after) {
    String path =
        "/rules?prefix="
            + from
            + (limit == null ? "" : "&limit=" + limit)
            + (after == null ? "" : "&after=" + after);
    return call(HttpMethod.GET, path, administrator(tenant, SOMEBODY), "", headers -> {});
  }
}
