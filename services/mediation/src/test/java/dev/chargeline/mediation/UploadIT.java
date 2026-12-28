package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.mediation.application.FileList.UsageFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class UploadIT extends MediationTest {

  private static final Path VOLUME = Path.of("target", "volume").toAbsolutePath();

  @Test
  void theFileOfThePlanIsKeptUnderItsHash() throws IOException {
    line("+9995550100");
    byte[] text =
        """
        H|clg-csv-1|TT-PGW-01|000042|2027-01-16T09:00:00Z
        R|rec-000001|SUPI|imsi-001010000000001|10|2027-01-16T08:00:00Z|600|1048576|4194304||00101|ch-77001|1|F
        R|rec-000002|MSISDN|+9995550100|30|2027-01-16T08:05:00Z|125|||125|00101|ch-77002|1|F
        T|2|5243005
        """
            .getBytes(StandardCharsets.UTF_8);

    UsageFile file = finished(accepted(upload("../../etc/passwd\u0000", text)));

    assertThat(counts(file)).containsExactly(2L, 1L, 0L, 1L, 0L);
    assertThat(file.name()).isEqualTo("passwd");
    assertThat(file.sequence()).isEqualTo(42);
    assertThat(Files.readAllBytes(VOLUME.resolve(operator.toString()).resolve(file.sha256())))
        .isEqualTo(text);
    assertThat(sent("usage.normalized").getFirst().get("units").asLong()).isEqualTo(125);
    assertThat(get(tomas(), "/files/" + file.id()).text("state")).isEqualTo("DONE");
    assertThat(get(tomas(), "/files?source=TT-PGW-01").body().get("items")).hasSize(1);
    assertThat(get(tomas(), "/files?source=TT-PGW-02").body().get("items")).isEmpty();
  }

  @Test
  void aHeaderThatCannotBeTrueIsRefusedAtOnce() {
    refused("", 422, "file.empty");
    refused("hello\n", 422, "file.header-invalid");
    refused("H|clg-csv-1|TT-NONE-1|1|2027-01-16T09:00:00Z\nT|0|0\n", 422, "source.unknown");
    refused("H|clg-csv-9|TT-PGW-01|1|2027-01-16T09:00:00Z\nT|0|0\n", 422, "file.format-wrong");
    refused(
        "{\"line\":\"H\",\"format\":\"clg-jsonl-1\",\"source\":\"TT-PGW-01\",\"sequence\":\"1\","
            + "\"madeAt\":\"2027-01-16T09:00:00Z\"}\n",
        422,
        "file.format-wrong");
    assertThat(count("select count(*) from usage_file")).isZero();
    assertThat(VOLUME.resolve(operator.toString())).isEmptyDirectory();
  }

  @Test
  void aFilePastTheLimitIsRefused() {
    byte[] large = new byte[(64 << 20) + 1];
    Arrays.fill(large, (byte) 'x');

    Answer answer = upload(large);

    assertThat(answer.status()).isEqualTo(413);
    assertThat(answer.problem()).isEqualTo("file.too-large");
  }

  @Test
  void onlyAFormWithAFileIsAnUpload() {
    assertThat(post(tomas(), "/files", Map.of("file", "x")).status()).isEqualTo(415);
    assertThat(upload(greta(), "usage.csv", new byte[] {'H'}).status()).isEqualTo(403);
  }

  @Test
  void aFilterThatCannotBeReadIsRefused() {
    for (String path :
        List.of("/files?source=tt", "/suspense?reason=\u0004", "/suspense?reason=X")) {
      assertThat(get(tomas(), path).status()).as(path).isEqualTo(400);
    }
  }

  @Test
  void aLineOfTheFileThatCannotBeReadRejectsIt() {
    String head = "H|clg-csv-1|TT-PGW-01|1|2027-01-16T09:00:00Z\n";
    rejected(head + "\n".repeat(100_000), "FILE_LINE_INVALID", 2);
    rejected(head + "R|" + "x".repeat(2_000_000), "FILE_LINE_TOO_LONG", 2);
    rejected(head + "R|a\u0000b\nT|1|0\n", "FILE_LINE_INVALID", 2);
    rejected(head + "T|-1|0\n", "FILE_TRAILER_MISMATCH", 2);
    rejected(head, "FILE_TRAILER_MISSING", 1);
  }

  private void rejected(String text, String reason, long line) {
    UsageFile file = finished(accepted(upload(text.getBytes(StandardCharsets.UTF_8))));
    assertThat(file.state()).isEqualTo("REJECTED");
    assertThat(file.rejectReason() + " " + file.rejectLine()).isEqualTo(reason + " " + line);
  }

  private void refused(String text, int status, String problem) {
    Answer answer = upload(text.getBytes(StandardCharsets.UTF_8));
    assertThat(answer.status()).as(problem).isEqualTo(status);
    assertThat(answer.problem()).isEqualTo(problem);
  }
}
