package dev.chargeline.insight;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.insight.application.Anchors;
import dev.chargeline.insight.application.Rows;
import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.platform.core.AuditChain;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.PinnedImages;
import dev.chargeline.platform.test.ScriptRun;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

class AuditTamperIT extends InsightTest {

  private static final Path FOLDER = Path.of("target/audit-anchors").toAbsolutePath();

  @Autowired private Anchors anchors;
  @TempDir private Path noAnchors;

  @BeforeEach
  void fiveChanges() {
    for (int number = 1; number <= 5; number++) {
      record(
          operator,
          Change.of("user.change", "user", "nadia \"ö\" \uD83D\uDE00\n" + number)
              .because("asked for")
              .from(Map.of("price", 10.50, "\uFF5E", 1, "\uD83D\uDE00", 2))
              .to(Map.of("price", 0.0000001, "big", 12345678901234567890.0, "none", List.of())));
    }
    awaitArchived(operator, 5);
  }

  @Test
  void aTrailNobodyTouchedIsWhole() {
    anchors.write();

    ScriptRun check = verify(FOLDER);

    assertThat(check.output()).startsWith("OK 1..5\ncompared with the anchors up to 5, ");
    assertThat(check.exit()).isZero();
  }

  @Test
  void aTrailThatGrowsDuringTheCheckIsWhole() throws InterruptedException {
    Thread work =
        Thread.ofVirtual()
            .start(
                () -> {
                  while (!Thread.currentThread().isInterrupted()) {
                    record(operator, Change.of("plan.close", "plan", "gold"));
                    anchors.write();
                  }
                });
    try {
      for (int run = 0; run < 5; run++) {
        assertThat(verify(FOLDER).output()).startsWith("OK 1..");
      }
    } finally {
      work.interrupt();
      work.join();
    }
  }

  @Test
  void anEndCutOffInTheArchiveIsKnownToTheAnchor() {
    anchors.write();
    change("delete from audit_archive where tenant_id = ? and seq > 3");
    change(
        """
        update audit_archive_chain c set last_seq = e.seq, last_hash = e.hash
          from audit_archive e where c.tenant_id = ? and e.tenant_id = c.tenant_id and e.seq = 3
        """);

    assertThat(verify(FOLDER).output()).startsWith("BROKEN at 4: ").contains("archive", "anchor");
  }

  @Test
  void anEntryAddedBehindTheEndIsFound() {
    change(
        """
        insert into audit_entry (tenant_id, seq, id, actor_id, actor_kind, action, subject_type,
          subject_id, at, prev_hash, hash)
        select tenant_id, 6, uuidv7(), 'x', 'USER', 'a', 't', 's', now(), prev_hash, hash
          from audit_entry where tenant_id = ? and seq = 5
        """);

    assertBroken(6, "insight");
  }

  @Test
  void aTornLineInTheAnchorsStopsNeitherTheNextOneNorTheCheck() throws IOException {
    anchors.write();
    Path file;
    try (var files = Files.list(FOLDER)) {
      file = files.max(Path::compareTo).orElseThrow();
    }
    Files.writeString(file, "2026-12-24T08:00:0", StandardOpenOption.APPEND);
    anchors.write();

    assertThat(ofThisOperator()).hasSize(2);
    ScriptRun check = verify(FOLDER);
    assertThat(check.output()).startsWith("OK 1..5\n").contains("cannot be read");
    assertThat(check.exit()).isZero();
  }

  @Test
  void aChangedReasonIsFoundAtItsNumber() {
    change("update audit_entry set reason = 'nothing' where tenant_id = ? and seq = 2");

    assertBroken(2, "insight");
  }

  @Test
  void aDeletedEntryIsFoundAtItsNumber() {
    change("delete from audit_entry where tenant_id = ? and seq = 3");

    assertBroken(3, "insight");
  }

  @Test
  void aDeletedEndIsFound() {
    change("delete from audit_entry where tenant_id = ? and seq = 5");
    assertBroken(5, "insight");

    change(
        """
        update audit_chain c set last_seq = e.seq, last_hash = e.hash
          from audit_entry e where c.tenant_id = ? and e.tenant_id = c.tenant_id and e.seq = 4
        """);
    assertBroken(5, "archive");
  }

  @Test
  void aChainThatWasWorkedOutAgainFromTheSecondEntryDiffersFromTheArchive() {
    rewriteFromTheSecond("audit_entry", "audit_chain");

    assertBroken(2, "archive");
  }

  @Test
  void aRewriteInBothPlacesDiffersFromTheAnchor() {
    anchors.write();
    rewriteFromTheSecond("audit_entry", "audit_chain");
    rewriteFromTheSecond("audit_archive", "audit_archive_chain");
    assertThat(verify(noAnchors).output())
        .isEqualTo(
            "OK 1..5\nno anchor to compare with: a chain written again as a whole would pass\n");

    ScriptRun check = verify(FOLDER);

    assertThat(check.output()).startsWith("BROKEN at 5").contains("anchor");
    assertThat(check.exit()).isEqualTo(1);
  }

  @Test
  void theAnchorFileOnlyGrows() throws IOException {
    anchors.write();
    List<String> before = ofThisOperator();

    record(operator, Change.of("plan.close", "plan", "gold"));
    awaitArchived(operator, 6);
    anchors.write();

    List<String> after = ofThisOperator();
    assertThat(after).hasSize(before.size() + 1).startsWith(before.toArray(String[]::new));
    assertThat(after.getLast()).contains(" insight 6 ");
  }

  @Test
  void anUnknownOperatorOrServiceIsRefused() {
    assertThat(run(FOLDER, "insight", "nobody"))
        .isEqualTo(new ScriptRun(1, "insight knows no operator nobody\n"));
    assertThat(run(FOLDER, "nothing", slugOf(operator)).exit()).isEqualTo(64);
    assertThat(run(FOLDER, "insight", "x' or '1'='1").output())
        .isEqualTo("insight knows no operator x' or '1'='1\n");
  }

  private static List<String> lines() throws IOException {
    try (var files = Files.list(FOLDER)) {
      return files.sorted().map(AuditTamperIT::read).flatMap(List::stream).toList();
    }
  }

  private List<String> ofThisOperator() throws IOException {
    return lines().stream().filter(line -> line.contains(operator.toString())).toList();
  }

  private static List<String> read(Path file) {
    try {
      return Files.readAllLines(file);
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }

  private void change(String statement) {
    owner().update(statement, operator);
  }

  private void rewriteFromTheSecond(String entries, String heads) {
    List<Recorded> chain =
        owner()
            .query(
                """
                select 'insight' as service, tenant_id, seq, id, actor_id, actor_kind, role, action,
                       subject_type, subject_id, reason, host(source_ip) as source_ip, trace_id,
                       before::text, after::text, at, encode(prev_hash, 'hex') as prev_hash,
                       encode(hash, 'hex') as hash
                  from %s where tenant_id = ? order by seq
                """
                    .formatted(entries),
                Rows::recorded,
                operator);
    byte[] hash = HexFormat.of().parseHex(chain.getFirst().hash());
    for (Recorded entry : chain.subList(1, 5)) {
      Recorded changed = entry.seq() == 2 ? Chains.withReason(entry, "never said") : entry;
      byte[] next = AuditChain.next(hash, changed.entry());
      owner()
          .update(
              "update %s set reason = ?, prev_hash = ?, hash = ? where tenant_id = ? and seq = ?"
                  .formatted(entries),
              changed.reason(),
              hash,
              next,
              operator,
              entry.seq());
      hash = next;
    }
    owner()
        .update("update %s set last_hash = ? where tenant_id = ?".formatted(heads), hash, operator);
  }

  private void assertBroken(long seq, String where) {
    ScriptRun check = verify(noAnchors);
    assertThat(check.output()).startsWith("BROKEN at " + seq + ": ").contains(where);
    assertThat(check.exit()).isEqualTo(1);
  }

  private ScriptRun verify(Path folder) {
    return run(folder, "insight", slugOf(operator));
  }

  private static ScriptRun run(Path folder, String service, String slug) {
    return ScriptRun.of(
        Map.of(
            "CHARGELINE_POSTGRES_CONTAINER", LocalServices.postgres().containerId(),
            "CHARGELINE_AUDIT_ANCHORS", folder.toString()),
        PinnedImages.REPOSITORY.resolve("scripts/verify-audit.sh").toString(),
        service,
        slug);
  }
}
