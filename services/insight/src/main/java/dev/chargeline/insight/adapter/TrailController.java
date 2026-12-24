package dev.chargeline.insight.adapter;

import dev.chargeline.insight.adapter.generated.AuditDetail;
import dev.chargeline.insight.adapter.generated.AuditItem;
import dev.chargeline.insight.adapter.generated.AuditPage;
import dev.chargeline.insight.adapter.generated.ChainResult;
import dev.chargeline.insight.adapter.generated.TrailApi;
import dev.chargeline.insight.adapter.generated.Verification;
import dev.chargeline.insight.application.Table;
import dev.chargeline.insight.application.Trail;
import dev.chargeline.insight.application.Trail.Place;
import dev.chargeline.insight.application.Verifications;
import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.insight.domain.Search;
import dev.chargeline.platform.core.CanonicalJson;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Problems;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class TrailController implements TrailApi {

  private static final String LIST = "audit";

  private final Trail trail;
  private final Table table;
  private final Verifications verifications;
  private final Cursors cursors;
  private final String traceAddress;

  TrailController(
      Trail trail,
      Table table,
      Verifications verifications,
      Cursors cursors,
      @Value("${chargeline.insight.trace-address}") String traceAddress) {
    this.trail = trail;
    this.table = table;
    this.verifications = verifications;
    this.cursors = cursors;
    this.traceAddress = traceAddress;
  }

  @Override
  @RequiresPermission(Permission.AUDIT_READ)
  public ResponseEntity<AuditPage> searchAudit(
      String subjectType,
      String subjectId,
      String actor,
      String action,
      LocalDate from,
      LocalDate to,
      Integer limit,
      String after) {
    int size = Cursors.size(limit);
    Search search = search(subjectType, subjectId, actor, action, from, to);
    String list = LIST + " " + CanonicalJson.of(search.fields());
    List<String> position = cursors.read(list, after, 2);
    Place place =
        position.isEmpty()
            ? null
            : new Place(Instant.parse(position.get(0)), UUID.fromString(position.get(1)));
    List<Recorded> found = trail.search(search, place, size + 1);
    AuditPage page = new AuditPage(found.stream().limit(size).map(TrailController::item).toList());
    if (found.size() > size) {
      Recorded last = found.get(size - 1);
      page.next(cursors.after(list, last.at().toString(), last.id().toString()));
    }
    return ResponseEntity.ok(page);
  }

  @Override
  @RequiresPermission(Permission.AUDIT_READ)
  public ResponseEntity<Resource> exportAudit(
      String subjectType,
      String subjectId,
      String actor,
      String action,
      LocalDate from,
      LocalDate to) {
    return ResponseEntity.ok()
        .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-trail.csv\"")
        .body(
            new InputStreamResource(
                table.of(search(subjectType, subjectId, actor, action, from, to))));
  }

  @Override
  @RequiresPermission(Permission.AUDIT_READ)
  public ResponseEntity<AuditDetail> readAuditEntry(UUID id) {
    Recorded entry = trail.read(id).orElseThrow(TrailController::unknown);
    return ResponseEntity.ok(
        new AuditDetail(item(entry), orEmpty(entry.before()), orEmpty(entry.after()), entry.hash())
            .sourceIp(entry.sourceIp())
            .traceId(entry.traceId())
            .traceAddress(traceAddress(entry.traceId())));
  }

  private String traceAddress(String trace) {
    return trace == null || traceAddress.isEmpty()
        ? null
        : traceAddress.replace("{traceId}", trace);
  }

  @Override
  @RequiresPermission(Permission.AUDIT_READ)
  public ResponseEntity<Verification> verifyAudit() {
    return ResponseEntity.accepted().body(shown(verifications.ask()));
  }

  @Override
  @RequiresPermission(Permission.AUDIT_READ)
  public ResponseEntity<Verification> readVerification(UUID id) {
    return ResponseEntity.ok(shown(verifications.read(id).orElseThrow(TrailController::unknown)));
  }

  private static Search search(
      String subjectType,
      String subjectId,
      String actor,
      String action,
      LocalDate from,
      LocalDate to) {
    requireLength(subjectType, 40);
    requireLength(subjectId, 200);
    requireLength(actor, 80);
    requireLength(action, 80);
    requireYear(from);
    requireYear(to);
    if (subjectType != null && subjectId == null) {
      throw invalid("subjectType is given together with subjectId.");
    }
    if (from != null && to != null && from.isAfter(to)) {
      throw invalid("The first day is after the last day.");
    }
    return new Search(subjectType, subjectId, actor, action, from, to);
  }

  private static void requireLength(String value, int most) {
    if (value != null && (value.isEmpty() || value.length() > most)) {
      throw invalid("A filter has 1 to " + most + " letters.");
    }
  }

  private static void requireYear(LocalDate day) {
    if (day != null && (day.getYear() < 1 || day.getYear() > 9999)) {
      throw invalid("A day has a year from 1 to 9999.");
    }
  }

  private static ErrorResponseException invalid(String detail) {
    return Problems.refusal(HttpStatus.BAD_REQUEST, "filter-invalid", detail);
  }

  private static ErrorResponseException unknown() {
    return Problems.refusal(HttpStatus.NOT_FOUND, "audit.unknown", "There is no such entry.");
  }

  private static Map<String, Object> orEmpty(Map<String, Object> values) {
    return values == null ? Map.of() : values;
  }

  private static AuditItem item(Recorded entry) {
    return new AuditItem(
            entry.id(),
            entry.service(),
            entry.seq(),
            entry.at(),
            entry.actorId(),
            AuditItem.ActorKindEnum.fromValue(entry.actorKind()),
            entry.action(),
            entry.subjectType(),
            entry.subjectId())
        .role(entry.role())
        .reason(entry.reason());
  }

  private static Verification shown(dev.chargeline.insight.domain.Verification check) {
    Verification shown =
        new Verification(check.id(), check.askedAt()).finishedAt(check.finishedAt());
    if (check.chains() != null) {
      shown.chains(check.chains().stream().map(TrailController::result).toList());
    }
    return shown;
  }

  private static ChainResult result(dev.chargeline.insight.domain.Verification.Chain chain) {
    ChainResult result =
        new ChainResult(chain.service(), chain.entries()).brokenAt(chain.brokenAt());
    return chain.fault() == null
        ? result
        : result.fault(ChainResult.FaultEnum.fromValue(chain.fault().name()));
  }
}
