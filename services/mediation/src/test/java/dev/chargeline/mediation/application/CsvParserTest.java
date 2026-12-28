package dev.chargeline.mediation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.chargeline.mediation.application.UsageFileReader.Format;
import dev.chargeline.mediation.domain.FileRefused;
import dev.chargeline.mediation.domain.FileRefused.Reason;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CsvParserTest {

  private static final String H = "H|clg-csv-1|LK-PGW-01|000042|2027-01-16T09:00:00Z\n";
  private static final String R =
      "R|rec-1|SUPI|imsi-001010000000001|10|2027-01-16T08:00:00Z|600|1|2||00101|ch-1|1|F\n";
  private static final String T = "T|1|3\n";

  static Stream<Arguments> brokenFiles() {
    return Stream.of(
        broken("nothing at all", "", Reason.FILE_HEADER_INVALID, 1),
        broken("no header", R + T, Reason.FILE_HEADER_INVALID, 1),
        broken("a byte order mark", "\uFEFF" + H + R + T, Reason.FILE_LINE_INVALID, 1),
        broken("another format", H.replace("csv-1", "csv-2") + R + T, Reason.FILE_FORMAT_WRONG, 1),
        broken(
            "another source", H.replace("PGW-01", "PGW-02") + R + T, Reason.FILE_SOURCE_WRONG, 1),
        broken(
            "a sequence with letters",
            H.replace("000042", "42a") + R + T,
            Reason.FILE_HEADER_INVALID,
            1),
        broken(
            "a header without a moment",
            H.replace("2027-01-16T09:00:00Z", "today") + R + T,
            Reason.FILE_HEADER_INVALID,
            1),
        broken("a second header", H + H + R + T, Reason.FILE_LINE_INVALID, 2),
        broken("an empty line", H + R + "\n" + T, Reason.FILE_LINE_INVALID, 3),
        broken(
            "a line of an unknown kind",
            H + R.replace("R|", "X|") + T,
            Reason.FILE_LINE_INVALID,
            2),
        broken("one field less", H + R.replace("|F", "") + T, Reason.FILE_LINE_INVALID, 2),
        broken(
            "a separator inside the record id",
            H + R.replace("rec-1", "rec|1") + T,
            Reason.FILE_LINE_INVALID,
            2),
        broken("a null byte", H + R.replace("rec-1", "rec\u0000") + T, Reason.FILE_LINE_INVALID, 2),
        broken("a line without an end", H + "R|" + "x".repeat(5000), Reason.FILE_LINE_TOO_LONG, 2),
        broken("no trailer", H + R, Reason.FILE_TRAILER_MISSING, 2),
        broken("a record after the trailer", H + R + T + R, Reason.FILE_LINE_AFTER_TRAILER, 4),
        Arguments.of(
            "bytes that are no text",
            (H + R.replace("rec-1", "réc") + T).getBytes(StandardCharsets.ISO_8859_1),
            Reason.FILE_NOT_UTF8,
            2));
  }

  private static Arguments broken(String name, String text, Reason reason, long line) {
    return Arguments.of(name, text.getBytes(StandardCharsets.UTF_8), reason, line);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("brokenFiles")
  void aBrokenFileIsRefusedWithReasonAndLine(String name, byte[] file, Reason reason, long line) {
    FileRefused refused =
        catchThrowableOfType(FileRefused.class, () -> ReadFile.read(file, Format.CSV));

    assertThat(refused.reason()).isEqualTo(reason);
    assertThat(refused.line()).isEqualTo(line);
  }
}
