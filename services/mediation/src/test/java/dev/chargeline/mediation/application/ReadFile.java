package dev.chargeline.mediation.application;

import dev.chargeline.mediation.application.UsageFileReader.Format;
import dev.chargeline.mediation.domain.FileCheck;
import dev.chargeline.mediation.domain.FileCheck.Contents;
import dev.chargeline.mediation.domain.FileLine;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

final class ReadFile {

  private ReadFile() {}

  static Contents csv(String text) throws IOException {
    return read(text.getBytes(StandardCharsets.UTF_8), Format.CSV);
  }

  static Contents jsonl(String text) throws IOException {
    return read(text.getBytes(StandardCharsets.UTF_8), Format.JSONL);
  }

  static Contents read(byte[] bytes, Format format) throws IOException {
    FileCheck check = new FileCheck(format.code(), "LK-PGW-01");
    try (UsageFileReader file = new UsageFileReader(new ByteArrayInputStream(bytes), format)) {
      for (Optional<FileLine> line = file.next(); line.isPresent(); line = file.next()) {
        check.next(line.get());
      }
    }
    return check.finished();
  }
}
