package dev.chargeline.mediation.adapter;

import dev.chargeline.mediation.adapter.generated.FilesApi;
import dev.chargeline.mediation.adapter.generated.Gap;
import dev.chargeline.mediation.adapter.generated.SuspenseReason;
import dev.chargeline.mediation.adapter.generated.UsageBatch;
import dev.chargeline.mediation.adapter.generated.UsageBatchResult;
import dev.chargeline.mediation.adapter.generated.UsageFile;
import dev.chargeline.mediation.adapter.generated.UsageFilePage;
import dev.chargeline.mediation.adapter.generated.UsageResult;
import dev.chargeline.mediation.adapter.generated.UsageSource;
import dev.chargeline.mediation.adapter.generated.UsageSourceList;
import dev.chargeline.mediation.adapter.generated.UsageValues;
import dev.chargeline.mediation.application.EventBatches;
import dev.chargeline.mediation.application.EventBatches.Answer;
import dev.chargeline.mediation.application.FileList;
import dev.chargeline.mediation.application.UsageFiles;
import dev.chargeline.mediation.domain.FileLine.Usage;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Problems;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@TenantSource(Kind.TOKEN)
class FileController implements FilesApi {

  private static final Pattern SOURCE = Pattern.compile("[A-Z0-9][A-Z0-9-]{1,19}");

  private final UsageFiles files;
  private final FileList list;
  private final EventBatches batches;
  private final Cursors cursors;

  FileController(UsageFiles files, FileList list, EventBatches batches, Cursors cursors) {
    this.files = files;
    this.list = list;
    this.batches = batches;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<UsageSourceList> listUsageSources() {
    return ResponseEntity.ok(
        new UsageSourceList(list.sources().stream().map(FileController::source).toList()));
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<UsageFilePage> listUsageFiles(String source, Integer limit, String after) {
    if (source != null && !SOURCE.matcher(source).matches()) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "parameter-invalid", "Name the source by its code.");
    }
    int size = Cursors.size(limit);
    String name = "usage files " + source;
    List<String> last = cursors.read(name, after, 1);
    List<FileList.UsageFile> found =
        list.page(source, last.isEmpty() ? null : UUID.fromString(last.getFirst()), size + 1);
    UsageFilePage page =
        new UsageFilePage(found.stream().limit(size).map(FileController::file).toList());
    if (found.size() > size) {
      page.next(cursors.after(name, found.get(size - 1).id().toString()));
    }
    return ResponseEntity.ok(page);
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<UsageFile> uploadUsageFile(MultipartFile file) {
    try (InputStream content = file.getInputStream()) {
      UUID id =
          files.receive(
              file.getOriginalFilename(),
              file.getSize(),
              content,
              Caller.current().orElseThrow().id());
      return ResponseEntity.accepted().body(file(list.read(id)));
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<UsageFile> readUsageFile(UUID id) {
    return ResponseEntity.ok(file(list.read(id)));
  }

  @Override
  @RequiresPermission(Permission.MEDIATION_OPERATE)
  public ResponseEntity<UsageBatchResult> sendUsageEvents(UsageBatch batch) {
    List<UsageValues> records = MediationProblems.given(batch.getRecords());
    return ResponseEntity.ok(
        new UsageBatchResult(
            batches
                .take(
                    MediationProblems.given(batch.getSource()),
                    records.stream().map(FileController::usage).toList())
                .stream()
                .map(FileController::result)
                .toList()));
  }

  private static Usage usage(UsageValues given) {
    UsageValues values = MediationProblems.given(given);
    return new Usage(
        orEmpty(values.getRecordId()),
        orEmpty(values.getIdentifierKind()),
        orEmpty(values.getIdentifier()),
        orEmpty(values.getRatingGroup()),
        orEmpty(values.getStart()),
        orEmpty(values.getSeconds()),
        orEmpty(values.getUplink()),
        orEmpty(values.getDownlink()),
        orEmpty(values.getOtherUnits()),
        orEmpty(values.getNetwork()),
        orEmpty(values.getChargingId()),
        orEmpty(values.getPart()),
        orEmpty(values.getLast()));
  }

  static UsageValues values(Usage raw) {
    return new UsageValues(
            raw.recordId(),
            raw.identifierKind(),
            raw.identifier(),
            raw.ratingGroup(),
            raw.start(),
            raw.seconds(),
            raw.part(),
            raw.last())
        .uplink(raw.uplink())
        .downlink(raw.downlink())
        .otherUnits(raw.otherUnits())
        .network(raw.network())
        .chargingId(raw.chargingId());
  }

  private static String orEmpty(String value) {
    return value == null ? "" : value;
  }

  private static UsageResult result(Answer answer) {
    return new UsageResult(
            answer.recordId(),
            answer.part(),
            UsageResult.ResultEnum.valueOf(answer.result().name()))
        .reason(answer.reason() == null ? null : SuspenseReason.valueOf(answer.reason().name()));
  }

  private static UsageSource source(FileList.UsageSource source) {
    return new UsageSource(
            source.code(),
            UsageSource.FormatEnum.fromValue(source.format()),
            source.isActive(),
            source.overlapsLive(),
            source.expectedEveryMinutes(),
            source.isSilent(),
            source.gaps().stream()
                .map(gap -> new Gap(gap.from(), gap.to(), gap.openedAt()))
                .toList())
        .lastSequence(source.lastSequence())
        .lastFileAt(source.lastFileAt());
  }

  private static UsageFile file(FileList.UsageFile file) {
    return new UsageFile(
            file.id(),
            file.source(),
            file.name(),
            file.sha256(),
            file.size(),
            file.sequence(),
            UsageFile.StateEnum.valueOf(file.state()),
            file.received(),
            file.accepted(),
            file.duplicate(),
            file.suspended(),
            file.rejected(),
            file.uploadedBy(),
            file.receivedAt())
        .records(file.records())
        .rejectReason(
            file.rejectReason() == null
                ? null
                : UsageFile.RejectReasonEnum.valueOf(file.rejectReason()))
        .rejectLine(file.rejectLine())
        .finishedAt(file.finishedAt());
  }
}
