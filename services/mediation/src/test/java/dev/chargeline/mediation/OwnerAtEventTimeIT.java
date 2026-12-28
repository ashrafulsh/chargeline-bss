package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OwnerAtEventTimeIT extends MediationTest {

  private static final String MOVE = "2027-01-10T12:00:00Z";

  @Test
  void aNumberThatMovedBillsTheOwnerOfThatDay() {
    UUID before = line(NUMBER);
    UUID after = UUID.randomUUID();
    lineIs(before, NUMBER, "TERMINATED", MOVE);
    lineIs(after, NUMBER, "ACTIVE", MOVE);

    loaded(
        at(
            at(at(new UsageFileText(SOURCE, 1), "a", "2027-01-09T23:00:00Z"), "b", MOVE),
            "c",
            "2027-01-10T11:59:59Z"));

    assertThat(owners())
        .containsExactly(
            "a " + accountOf(before), "b " + accountOf(after), "c " + accountOf(before));
  }

  @Test
  void theNewOwnerMayBeHeardOfFirst() {
    UUID before = line(NUMBER);
    UUID after = UUID.randomUUID();
    lineIs(after, NUMBER, "ACTIVE", MOVE);
    lineIs(before, NUMBER, "TERMINATED", MOVE);

    loaded(at(at(new UsageFileText(SOURCE, 1), "a", "2027-01-09T23:00:00Z"), "b", MOVE));

    assertThat(owners()).containsExactly("a " + accountOf(before), "b " + accountOf(after));
  }

  @Test
  void aNumberWithoutAnOwnerThatDayWaitsInSuspense() {
    UUID line = line(NUMBER);
    lineIs(line, NUMBER, "TERMINATED", MOVE);

    loaded(
        at(at(new UsageFileText(SOURCE, 1), "a", "2027-01-11T00:00:00Z"), "b", MOVE)
            .with("c", "+9995559999", 1));

    assertThat(
            owner()
                .queryForList(
                    """
                    select raw ->> 'recordId' || ' ' || reason from suspense_record
                     where tenant_id = ? order by 1
                    """,
                    String.class,
                    operator))
        .containsExactly("a NO_OWNER_AT_TIME", "b NO_OWNER_AT_TIME", "c UNKNOWN_IDENTIFIER");
  }

  @Test
  void aChangedNumberKeepsItsOldDays() {
    UUID line = line(NUMBER);
    lineIs(line, "+9995550777", "ACTIVE", MOVE);
    lineIs(line, "+9995550777", "ACTIVE", "2027-01-12T00:00:00Z");

    loaded(
        at(new UsageFileText(SOURCE, 1), "a", "2027-01-09T23:00:00Z")
            .with("b", "MSISDN", "+9995550777", "10", "2027-01-11T00:00:00Z", "1", "1", "1", "F"));

    assertThat(owners()).containsExactly("a " + accountOf(line), "b " + accountOf(line));
  }

  private static UsageFileText at(UsageFileText file, String id, String start) {
    return file.with(id, "MSISDN", NUMBER, "10", start, "1", "1", "1", "F");
  }

  private List<String> owners() {
    return owner()
        .queryForList(
            """
            select record_ref || ' ' || billing_account_id from usage_record
             where tenant_id = ? order by record_ref
            """,
            String.class,
            operator);
  }
}
