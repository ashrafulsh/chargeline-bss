package dev.chargeline.mediation;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class UsageFileText {

  static final String START = "2027-01-16T08:00:00Z";

  private final String source;
  private final long sequence;
  private final List<String> records = new ArrayList<>();
  private BigInteger units = BigInteger.ZERO;

  UsageFileText(String source, long sequence) {
    this.source = source;
    this.sequence = sequence;
  }

  UsageFileText with(String id, String number, long bytes) {
    return with(id, "MSISDN", number, "10", START, "600", Long.toString(bytes), "1", "F");
  }

  UsageFileText with(
      String id,
      String kind,
      String identifier,
      String group,
      String start,
      String seconds,
      String bytes,
      String part,
      String last) {
    records.add(
        String.join(
            "|",
            "R",
            id,
            kind,
            identifier,
            group,
            start,
            seconds,
            bytes,
            "",
            "",
            "00101",
            "ch-1",
            part,
            last));
    units = units.add(new BigInteger(bytes));
    return this;
  }

  byte[] bytes() {
    return bytes(records.size(), units.toString());
  }

  byte[] bytes(long count, String sum) {
    StringBuilder text =
        new StringBuilder("H|clg-csv-1|%s|%06d|2027-01-16T09:00:00Z\n".formatted(source, sequence));
    records.forEach(record -> text.append(record).append('\n'));
    return text.append("T|%d|%s\n".formatted(count, sum))
        .toString()
        .getBytes(StandardCharsets.UTF_8);
  }
}
