package dev.chargeline.mediation.domain;

import dev.chargeline.mediation.domain.FileLine.Header;
import dev.chargeline.mediation.domain.FileLine.Trailer;
import dev.chargeline.mediation.domain.FileLine.Usage;
import dev.chargeline.mediation.domain.FileRefused.Reason;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

public final class FileCheck {

  public record Contents(long sequence, Instant madeAt, long records) {}

  private static final Pattern SEQUENCE = Pattern.compile("[0-9]{1,18}");

  private final String format;
  private final String source;
  private long line;
  private long sequence;
  private Instant madeAt;
  private long records;
  private BigInteger units = BigInteger.ZERO;
  private boolean isClosed;

  public FileCheck(String format, String source) {
    this.format = format;
    this.source = source;
  }

  public void next(FileLine next) {
    line++;
    if (isClosed) {
      throw new FileRefused(Reason.FILE_LINE_AFTER_TRAILER, line);
    }
    if ((line == 1) != next instanceof Header) {
      throw new FileRefused(
          line == 1 ? Reason.FILE_HEADER_INVALID : Reason.FILE_LINE_INVALID, line);
    }
    switch (next) {
      case Header header -> open(header);
      case Usage usage -> {
        records++;
        units = units.add(usage.units());
      }
      case Trailer trailer -> close(trailer);
    }
  }

  public static long sequenceOf(Header header) {
    if (!SEQUENCE.matcher(header.sequence()).matches()) {
      throw new FileRefused(Reason.FILE_HEADER_INVALID, 1);
    }
    return Long.parseLong(header.sequence());
  }

  private void open(Header header) {
    if (!header.format().equals(format)) {
      throw new FileRefused(Reason.FILE_FORMAT_WRONG, line);
    }
    if (!header.source().equals(source)) {
      throw new FileRefused(Reason.FILE_SOURCE_WRONG, line);
    }
    sequence = sequenceOf(header);
    try {
      madeAt = Instant.parse(header.madeAt());
    } catch (DateTimeException noMoment) {
      throw new FileRefused(Reason.FILE_HEADER_INVALID, line);
    }
  }

  private void close(Trailer trailer) {
    boolean isWhole =
        WholeNumber.of(trailer.records()).equals(Optional.of(BigInteger.valueOf(records)))
            && WholeNumber.of(trailer.units()).equals(Optional.of(units));
    if (!isWhole) {
      throw new FileRefused(Reason.FILE_TRAILER_MISMATCH, line);
    }
    isClosed = true;
  }

  public long records() {
    return records;
  }

  public Contents finished() {
    if (line == 0) {
      throw new FileRefused(Reason.FILE_HEADER_INVALID, 1);
    }
    if (!isClosed) {
      throw new FileRefused(Reason.FILE_TRAILER_MISSING, line);
    }
    return new Contents(sequence, madeAt, records);
  }
}
