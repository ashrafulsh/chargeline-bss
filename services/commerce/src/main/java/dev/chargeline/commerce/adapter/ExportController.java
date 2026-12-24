package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.ExportApi;
import dev.chargeline.commerce.adapter.generated.ExportPage;
import dev.chargeline.commerce.application.Accounts;
import dev.chargeline.commerce.application.Subscriptions;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Problems;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@TenantSource(
    value = Kind.SERVICE_PATH,
    role = {"svc-charging", "svc-mediation", "svc-billing", "svc-insight"})
class ExportController implements ExportApi {

  private static final int MOST = 500;

  private final Accounts accounts;
  private final Subscriptions lines;

  ExportController(Accounts accounts, Subscriptions lines) {
    this.accounts = accounts;
    this.lines = lines;
  }

  @Override
  public ResponseEntity<ExportPage> exportAccounts(UUID tenantId, Integer limit, UUID after) {
    return page(accounts::export, "accountId", limit, after);
  }

  @Override
  public ResponseEntity<ExportPage> exportSubscriptions(UUID tenantId, Integer limit, UUID after) {
    return page(lines::export, "subscriptionId", limit, after);
  }

  private static ResponseEntity<ExportPage> page(
      BiFunction<UUID, Integer, List<JsonNode>> read, String key, int limit, UUID after) {
    if (limit < 1 || limit > MOST) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "limit-invalid", "A page has 1 to 500 entries.");
    }
    List<JsonNode> found = read.apply(after, limit + 1);
    ExportPage page = new ExportPage(List.copyOf(found.subList(0, Math.min(limit, found.size()))));
    return ResponseEntity.ok(
        found.size() > limit
            ? page.next(UUID.fromString(found.get(limit - 1).get(key).asString()))
            : page);
  }
}
