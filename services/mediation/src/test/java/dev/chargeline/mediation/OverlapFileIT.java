package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class OverlapFileIT extends MediationTest {

  @Test
  void repeatedRecordsOfAnotherFileAreDuplicates() {
    line(NUMBER);
    UsageFileText first = new UsageFileText(SOURCE, 1);
    UsageFileText second = new UsageFileText(SOURCE, 2);
    for (int no = 0; no < 300; no++) {
      first.with("rec-" + no, NUMBER, 5);
      second.with("rec-" + (200 + no), NUMBER, 5);
    }

    assertThat(counts(loaded(first))).containsExactly(300L, 300L, 0L, 0L, 0L);
    assertThat(counts(loaded(second))).containsExactly(300L, 200L, 100L, 0L, 0L);
    everythingAddsUp();
  }

  @Test
  void theSameNameOnAnotherDayIsAConflict() {
    line(NUMBER);
    loaded(new UsageFileText(SOURCE, 1).with("rec-1", NUMBER, 5));

    var second =
        loaded(
            new UsageFileText(SOURCE, 2)
                .with(
                    "rec-1", "MSISDN", NUMBER, "10", "2027-01-14T08:00:00Z", "600", "5", "1", "F"));

    assertThat(counts(second)).containsExactly(1L, 0L, 0L, 1L, 0L);
    assertThat(count("select count(*) from usage_record")).isEqualTo(1);
    everythingAddsUp();
  }

  @Test
  void theSameNameAtAnotherSourceIsAnotherRecord() {
    line(NUMBER);
    source("TT-PGW-02", "clg-csv-1", true);
    loaded(new UsageFileText(SOURCE, 1).with("rec-1", NUMBER, 5));

    assertThat(counts(loaded(new UsageFileText("TT-PGW-02", 1).with("rec-1", NUMBER, 5))))
        .containsExactly(1L, 1L, 0L, 0L, 0L);
  }

  @Test
  void twoFilesAtOnceWithTheSameNamesOnOtherDaysGiveOneRecordEach() {
    line(NUMBER);
    UsageFileText first = new UsageFileText(SOURCE, 1);
    UsageFileText second = new UsageFileText(SOURCE, 2);
    for (int no = 0; no < 3000; no++) {
      first.with("rec-" + no, NUMBER, 5);
      second.with(
          "rec-" + no, "MSISDN", NUMBER, "10", "2027-01-14T08:00:00Z", "600", "5", "1", "F");
    }

    UUID one = accepted(upload(first.bytes()));
    UUID other = accepted(upload(second.bytes()));

    assertThat(finished(one).accepted() + finished(other).accepted()).isEqualTo(3000);
    assertThat(read(one).suspended() + read(other).suspended()).isEqualTo(3000);
    assertThat(count("select count(distinct record_ref) from usage_record")).isEqualTo(3000);
    everythingAddsUp();
  }
}
