package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.CsvLines;
import dev.chargeline.mediation.domain.FileLine;
import dev.chargeline.mediation.domain.FileRefused;
import dev.chargeline.mediation.domain.FileRefused.Reason;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

final class UsageFileReader implements AutoCloseable {

  enum Format {
    CSV("clg-csv-1"),
    JSONL("clg-jsonl-1");

    private final String code;

    Format(String code) {
      this.code = code;
    }

    static Format of(String code) {
      return code.equals(CSV.code) ? CSV : JSONL;
    }

    String code() {
      return code;
    }
  }

  private static final int LONGEST_LINE = 4096;

  private final InputStream file;
  private final Format format;
  private final byte[] buffer = new byte[LONGEST_LINE];
  private long line;

  UsageFileReader(InputStream file, Format format) {
    this.file = new BufferedInputStream(file, 1 << 16);
    this.format = format;
  }

  Optional<FileLine> next() throws IOException {
    int size = 0;
    int next = file.read();
    if (next < 0) {
      return Optional.empty();
    }
    line++;
    while (next >= 0 && next != '\n') {
      if (size == LONGEST_LINE) {
        throw new FileRefused(Reason.FILE_LINE_TOO_LONG, line);
      }
      buffer[size++] = (byte) next;
      next = file.read();
    }
    if (size > 0 && buffer[size - 1] == '\r') {
      size--;
    }
    String text = decoded(size);
    if (!FileLine.isPlain(text)) {
      throw new FileRefused(Reason.FILE_LINE_INVALID, line);
    }
    return Optional.of(
        format == Format.CSV ? CsvLines.parsed(text, line) : JsonLines.parsed(text, line));
  }

  private String decoded(int size) {
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .decode(ByteBuffer.wrap(buffer, 0, size))
          .toString();
    } catch (CharacterCodingException broken) {
      throw new FileRefused(Reason.FILE_NOT_UTF8, line);
    }
  }

  @Override
  public void close() throws IOException {
    file.close();
  }
}
