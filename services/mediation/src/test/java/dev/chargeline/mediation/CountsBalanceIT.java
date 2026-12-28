package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.mediation.application.ControlTotals;
import dev.chargeline.mediation.application.FileList.UsageFile;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

class CountsBalanceIT extends MediationTest {

  @Autowired private ControlTotals totals;

  @Test
  void everyRecordEndsInOnePlace() {
    UUID line = line(NUMBER);
    UsageFileText text = new UsageFileText(SOURCE, 1);
    for (int no = 0; no < 942; no++) {
      text.with("rec-" + no, NUMBER, 1000 + no);
    }
    for (int no = 0; no < 30; no++) {
      text.with("rec-" + no, NUMBER, 1000 + no);
    }
    for (int no = 0; no < 5; no++) {
      text.with("rec-" + no, NUMBER, 5);
    }
    for (int no = 0; no < 20; no++) {
      text.with("unknown-" + no, "+9995559999", 7);
    }
    for (int no = 0; no < 3; no++) {
      text.with("bad-" + no, "MSISDN", NUMBER, "10", UsageFileText.START, "90000", "9", "1", "F");
    }

    UsageFile file = loaded(text);

    assertThat(file.state()).isEqualTo("DONE");
    assertThat(file.records()).isEqualTo(1000);
    assertThat(counts(file)).containsExactly(1000L, 942L, 30L, 28L, 0L);
    assertThat(count("select count(*) from usage_record")).isEqualTo(942);
    assertThat(
            owner()
                .queryForList(
                    """
                    select reason || ' ' || count(*) from suspense_record where tenant_id = ?
                     group by reason order by reason
                    """,
                    String.class,
                    operator))
        .containsExactly("BAD_VALUE 3", "CONFLICT 5", "UNKNOWN_IDENTIFIER 20");
    assertThat(sent("usage.normalized"))
        .hasSize(942)
        .allSatisfy(
            usage -> {
              assertThat(usage.get("accountId").asString()).isEqualTo(accountOf(line).toString());
              assertThat(usage.toString()).doesNotContain(NUMBER);
            });
    everythingAddsUp();

    totals.work();

    assertThat(sent("control.total"))
        .extracting(
            total ->
                total.get("measure").asString()
                    + " "
                    + total.get("count").asLong()
                    + " "
                    + total.path("units").asString("-"))
        .containsExactlyInAnyOrder(
            "usage.received 1000 -",
            "usage.accepted 942 " + (942 * 1000 + 942 * 941 / 2),
            "usage.duplicate 30 -",
            "usage.suspended 28 " + (5 * 5 + 20 * 7 + 3 * 9),
            "usage.rejected 0 -");
    totals.work();
    assertThat(sent("control.total")).hasSize(5);
  }

  @Test
  void theDatabaseRefusesAFileOutOfBalance() {
    line(NUMBER);
    UUID file = loaded(new UsageFileText(SOURCE, 1).with("rec-1", NUMBER, 5)).id();

    assertThat(
            List.of("accepted_count = 2", "received_count = 2", "duplicate_count = -1").stream()
                .map(
                    change -> {
                      try {
                        owner().update("update usage_file set " + change + " where id = ?", file);
                        return "taken";
                      } catch (DataIntegrityViolationException refused) {
                        return "refused";
                      }
                    }))
        .containsOnly("refused");
  }
}
