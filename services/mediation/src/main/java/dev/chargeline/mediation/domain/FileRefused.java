package dev.chargeline.mediation.domain;

public final class FileRefused extends RuntimeException {

  public enum Reason {
    FILE_HEADER_INVALID,
    FILE_FORMAT_WRONG,
    FILE_SOURCE_WRONG,
    FILE_LINE_INVALID,
    FILE_LINE_TOO_LONG,
    FILE_NOT_UTF8,
    FILE_TRAILER_MISSING,
    FILE_TRAILER_MISMATCH,
    FILE_LINE_AFTER_TRAILER
  }

  private final Reason reason;
  private final long line;

  public FileRefused(Reason reason, long line) {
    super(reason + " in line " + line);
    this.reason = reason;
    this.line = line;
  }

  public Reason reason() {
    return reason;
  }

  public long line() {
    return line;
  }
}
