package dev.chargeline.mediation.application;

import dev.chargeline.mediation.application.Entry.Source;
import dev.chargeline.mediation.application.FileTable.Work;
import dev.chargeline.mediation.application.UsageFileReader.Format;
import dev.chargeline.mediation.application.Volume.Stored;
import dev.chargeline.mediation.domain.FileCheck;
import dev.chargeline.mediation.domain.FileLine;
import dev.chargeline.mediation.domain.FileLine.Header;
import dev.chargeline.mediation.domain.FileLine.Usage;
import dev.chargeline.mediation.domain.FileRefused;
import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.mediation.domain.MediationRefused.Reason;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.JobQueue;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class UsageFiles {

  public static final JobQueue QUEUE =
      new JobQueue("mediation.file", Duration.ofSeconds(10), Duration.ofMinutes(2), 4);
  static final int CHUNK = 1000;

  public record Job(UUID fileId) {}

  private static final Logger LOG = LoggerFactory.getLogger(UsageFiles.class);
  private static final int LONGEST_NAME = 200;

  private final Volume volume;
  private final FileTable files;
  private final UsageTable usage;
  private final Intake intake;
  private final Outbox outbox;
  private final Audit audit;
  private final TransactionTemplate transaction;
  private final Clock clock;

  UsageFiles(
      Volume volume,
      FileTable files,
      UsageTable usage,
      Intake intake,
      Outbox outbox,
      Audit audit,
      TransactionTemplate transaction,
      Clock clock) {
    this.volume = volume;
    this.files = files;
    this.usage = usage;
    this.intake = intake;
    this.outbox = outbox;
    this.audit = audit;
    this.transaction = transaction;
    this.clock = clock;
  }

  public UUID receive(String name, long size, InputStream content, String person) {
    if (size > Volume.LARGEST_FILE) {
      throw new MediationRefused(Reason.FILE_TOO_LARGE);
    }
    try (Stored stored = volume.receive(content)) {
      if (stored.size() == 0) {
        throw new MediationRefused(Reason.FILE_EMPTY);
      }
      Header header = headerOf(stored);
      return transaction.execute(status -> accepted(safe(name), stored, header, person));
    }
  }

  private UUID accepted(String name, Stored stored, Header header, String person) {
    Source source =
        usage
            .lockedSource(header.source())
            .orElseThrow(() -> new MediationRefused(Reason.SOURCE_UNKNOWN));
    long sequence = FileCheck.sequenceOf(header);
    Instant now = clock.instant();
    UUID id = Uuid7.at(now);
    files
        .inTheWay(source.id(), header.format(), stored.sha256(), sequence)
        .ifPresent(
            reason -> {
              throw reason;
            });
    files.insert(id, source.id(), name, stored, sequence, person, now);
    files.moveSequence(source.id(), sequence, now);
    outbox.enqueue(QUEUE, List.of(new Message(id.toString(), "mediation.file", 1, new Job(id))));
    audit.record(
        Change.of("usage-file.upload", "usage-file", id.toString())
            .to(
                Map.of(
                    "source", source.code(),
                    "sequence", sequence,
                    "sha256", HexFormat.of().formatHex(stored.sha256()))));
    volume.keep(stored);
    return id;
  }

  private static Header headerOf(Stored stored) {
    try (InputStream content = Files.newInputStream(stored.path());
        UsageFileReader reader = new UsageFileReader(content, formatOf(stored))) {
      if (reader.next().orElse(null) instanceof Header header) {
        FileCheck.sequenceOf(header);
        return header;
      }
      throw new FileRefused(FileRefused.Reason.FILE_HEADER_INVALID, 1);
    } catch (FileRefused refused) {
      throw refused.reason() == FileRefused.Reason.FILE_LINE_INVALID
          ? new FileRefused(FileRefused.Reason.FILE_HEADER_INVALID, 1)
          : refused;
    } catch (IOException failed) {
      throw new UncheckedIOException(failed);
    }
  }

  private static Format formatOf(Stored stored) throws IOException {
    try (InputStream content = Files.newInputStream(stored.path())) {
      return content.read() == '{' ? Format.JSONL : Format.CSV;
    }
  }

  private static String safe(String name) {
    if (name == null) {
      return "upload";
    }
    String last = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
    StringBuilder plain = new StringBuilder();
    last.codePoints()
        .filter(sign -> FileLine.isPlain(Character.toString(sign)))
        .filter(sign -> Character.getType(sign) != Character.FORMAT)
        .limit(LONGEST_NAME / 2)
        .forEach(plain::appendCodePoint);
    return plain.isEmpty() ? "upload" : plain.toString();
  }

  public void work(UUID id) {
    Optional<Work> found = transaction.execute(status -> files.work(id));
    if (found.isEmpty() || found.get().isFinished()) {
      return;
    }
    Work work = found.get();
    try {
      if (!work.isChecked()) {
        long records = checked(work);
        transaction.executeWithoutResult(status -> files.isChecked(id, records));
      }
      readOn(work);
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    } catch (Refusal refusal) {
      transaction.executeWithoutResult(status -> reject(work, refusal));
    }
  }

  private static final class Refusal extends Exception {

    private static final long serialVersionUID = 1L;

    private final transient FileRefused why;
    private final long records;

    Refusal(FileRefused why, long records) {
      super(why);
      this.why = why;
      this.records = records;
    }
  }

  private long checked(Work work) throws IOException, Refusal {
    FileCheck check = new FileCheck(work.format(), work.source().code());
    try (UsageFileReader reader = reader(work)) {
      for (var line = reader.next(); line.isPresent(); line = reader.next()) {
        check.next(line.get());
      }
      return check.finished().records();
    } catch (FileRefused refused) {
      throw new Refusal(refused, check.records());
    }
  }

  private void reject(Work work, Refusal refusal) {
    usage.lockedSource(work.source().code());
    if (files.reject(work, refusal.why, refusal.records, clock.instant())) {
      LOG.warn("file {} is rejected: {}", work.id(), refusal.why.getMessage());
    }
  }

  private void readOn(Work work) throws IOException {
    try (UsageFileReader reader = reader(work)) {
      reader.next();
      int chunk = 0;
      List<Usage> records = nextChunk(reader);
      while (!records.isEmpty()) {
        chunk++;
        if (chunk > work.lastChunk()) {
          take(work, chunk, records);
        }
        records = nextChunk(reader);
      }
    }
    transaction.executeWithoutResult(status -> files.isDone(work.id(), clock.instant()));
  }

  private static List<Usage> nextChunk(UsageFileReader reader) throws IOException {
    List<Usage> records = new ArrayList<>(CHUNK);
    while (records.size() < CHUNK && reader.next().orElse(null) instanceof Usage record) {
      records.add(record);
    }
    return records;
  }

  private void take(Work work, int chunk, List<Usage> records) {
    transaction.executeWithoutResult(
        status -> {
          if (files.startChunk(work, chunk)) {
            intake.take(
                records.stream()
                    .map(record -> Entry.fresh(work.source(), work.id(), record, work.receivedAt()))
                    .toList());
          }
        });
  }

  private UsageFileReader reader(Work work) throws IOException {
    return new UsageFileReader(volume.open(work.sha256()), Format.of(work.format()));
  }
}
