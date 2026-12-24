package dev.chargeline.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.EventConsumer;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

class ArchiveIT extends InsightTest {

  @Autowired private EventConsumer consumer;
  @Autowired private MeterRegistry metrics;

  @Test
  void anEntryOfAServiceArrivesWithItsHashAndEveryField() {
    record(
        operator,
        Change.of("plan.change", "plan", "gold")
            .because("the customer asked")
            .from(Map.of("price", 10.5))
            .to(Map.of("price", 12)));
    record(operator, Change.of("plan.close", "plan", "gold"));

    awaitArchived(operator, 2);

    String columns =
        """
        seq, id, actor_id, actor_kind, role, action, subject_type, subject_id, reason, source_ip,
        trace_id, before, after, at, prev_hash, hash
        """;
    assertThat(
            owner()
                .queryForObject(
                    """
                    select count(*) from (
                      select %1$s from audit_entry where tenant_id = ?
                      intersect
                      select %1$s from audit_archive where tenant_id = ? and service = 'insight') as same
                    """
                        .formatted(columns),
                    Long.class,
                    operator,
                    operator))
        .isEqualTo(2);
    assertThat(findings()).isEmpty();
  }

  @Test
  void aBadEntryStopsTheArchiveInsteadOfBeingLeftOut() {
    assertThat(consumer.strict()).isTrue();
  }

  @Test
  void anEntryThatNeverArrivedIsFound() {
    List<Recorded> chain = Chains.of(operator, "commerce", 5);

    double before = found("GAP");
    keep(operator, chain.subList(0, 2));
    keep(operator, chain.subList(3, 5));

    assertThat(findings()).containsExactly("commerce 3 GAP");
    assertThat(found("GAP")).isEqualTo(before + 1);
    assertThat(archived(operator, "commerce")).isEqualTo(4);
  }

  @Test
  void anEntryThatWasChangedOnTheWayIsFoundAndKept() {
    List<Recorded> chain = Chains.of(operator, "commerce", 3);

    keep(
        operator,
        List.of(chain.get(0), Chains.withReason(chain.get(1), "never said"), chain.get(2)));

    assertThat(findings()).containsExactly("commerce 2 CHANGED");
    assertThat(archived(operator, "commerce")).isEqualTo(3);
  }

  @Test
  void aNumberThatWasUsedBeforeIsFoundAndTheFirstEntryStays() {
    keep(operator, Chains.of(operator, "commerce", 3));

    keep(operator, Chains.of(operator, "commerce", 4));

    assertThat(findings())
        .containsExactly(
            "commerce 1 REPEATED",
            "commerce 2 REPEATED",
            "commerce 3 REPEATED",
            "commerce 4 CHANGED");
    assertThat(archived(operator, "commerce")).isEqualTo(7);
  }

  @Test
  void theChainsOfTwoServicesAreApart() {
    keep(
        operator,
        List.of(
            Chains.of(operator, "commerce", 1).getFirst(),
            Chains.of(operator, "billing", 1).getFirst()));

    assertThat(findings()).isEmpty();
  }

  @Test
  void anEntryOfAnotherOperatorIsRefused() {
    List<Recorded> foreign = Chains.of(newOperator("UTC"), "commerce", 1);

    assertThatThrownBy(() -> keep(operator, foreign)).isInstanceOf(DataAccessException.class);
  }

  @Test
  void fiftyEntriesCostAsMuchAsOne() {
    List<Recorded> chain = Chains.of(operator, "commerce", 51);
    int one = trips.during(() -> keep(operator, chain.subList(0, 1)));

    int fifty = trips.during(() -> keep(operator, chain.subList(1, 51)));

    assertThat(fifty).isEqualTo(one).isEqualTo(2);
  }

  @Test
  void theServiceMayNotChangeWhatItKeeps() {
    keep(operator, Chains.of(operator, "commerce", 1));

    for (String change :
        List.of(
            "update audit_archive set reason = 'x'",
            "delete from audit_archive",
            "delete from audit_finding",
            "truncate audit_archive")) {
      assertThatThrownBy(() -> inside(operator, () -> database.sql(change).update()))
          .hasStackTraceContaining("permission denied");
    }
  }

  private double found(String fault) {
    return metrics.get("cl.audit.findings").tag("fault", fault).counter().count();
  }

  private List<String> findings() {
    return owner()
        .queryForList(
            "select service || ' ' || seq || ' ' || fault from audit_finding where tenant_id = ? order by service, seq",
            String.class,
            operator);
  }
}
