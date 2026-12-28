package dev.chargeline.mediation.domain;

import dev.chargeline.mediation.domain.FileRefused.Reason;

public final class CsvLines {

  private static final int HEADER = 5;
  private static final int USAGE = 14;
  private static final int TRAILER = 3;

  private CsvLines() {}

  public static FileLine parsed(String text, long line) {
    String[] field = text.split("\\|", -1);
    if (field[0].equals("H") && field.length == HEADER) {
      return new FileLine.Header(field[1], field[2], field[3], field[4]);
    }
    if (field[0].equals("R") && field.length == USAGE) {
      return new FileLine.Usage(
          field[1], field[2], field[3], field[4], field[5], field[6], field[7], field[8], field[9],
          field[10], field[11], field[12], field[13]);
    }
    if (field[0].equals("T") && field.length == TRAILER) {
      return new FileLine.Trailer(field[1], field[2]);
    }
    throw new FileRefused(Reason.FILE_LINE_INVALID, line);
  }
}
