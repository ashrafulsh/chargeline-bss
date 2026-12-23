package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.RoundTrips;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(RoundTrips.class)
class RoundTripsIT extends RulesTest {

  @Autowired private RoundTrips trips;
  @Autowired private JdbcTemplate database;

  private final String prefix = fresh();

  @Test
  void aReaderThatWorksPerRowIsFoundOut() {
    fill(50);
    assertThat(readingEachRow(50) - readingEachRow(1)).isEqualTo(49);
  }

  @Test
  void aReaderForListsNeedsTheSameForOneRowAndForFifty() {
    fill(50);
    assertThat(readingTheList(50)).isEqualTo(readingTheList(1)).isEqualTo(1);
  }

  @Test
  void aBatchIsOneRoundTrip() {
    List<Object[]> labels = Stream.of("a", "b", "c").map(label -> new Object[] {label}).toList();
    assertThat(
            trips.during(
                () ->
                    database.batchUpdate("update rules set label = label where label = ?", labels)))
        .isEqualTo(1);
  }

  @Test
  void aCallAsksOnceWhetherItsOperatorIsActive() {
    fill(3);
    trips.during(
        () ->
            call(
                HttpMethod.GET,
                "/rules?prefix=" + prefix,
                administrator(LARKFIELD, SOMEBODY),
                "",
                headers -> {}));
    assertThat(trips.seen()).hasSize(2);
    assertThat(trips.seen().getFirst()).contains("from tenant where id = ?");
  }

  private int readingEachRow(int count) {
    List<UUID> ids =
        in(() -> rows.after(prefix, List.of(), count)).stream()
            .map(RulesController.Item::id)
            .toList();
    return trips.during(() -> in(() -> ids.stream().map(rows::version).toList()));
  }

  private int readingTheList(int count) {
    return trips.during(() -> in(() -> rows.after(prefix, List.of(), count)));
  }

  private void fill(int count) {
    in(() -> IntStream.range(0, count).mapToObj(number -> rows.add(prefix + number)).toList());
  }

  private static <T> List<T> in(java.util.function.Supplier<List<T>> work) {
    return TenantContext.call(LARKFIELD, work::get);
  }
}
