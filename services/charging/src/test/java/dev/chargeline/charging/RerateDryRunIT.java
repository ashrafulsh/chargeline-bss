package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RerateDryRunIT extends CorrectionScenes {

  private static final List<String> TABLES =
      List.of(
          "charge",
          "bucket",
          "balance_entry",
          "usage_match",
          "unfunded_usage",
          "record_outcome",
          "charging_session",
          "reservation",
          "charging_account",
          "allowance_period");

  @Test
  void aDryRunChangesNothingAndTellsWhatARunDoes() {
    UUID line = lineOf("PREPAID", "0.00", 1, false, "0.05");
    for (int number = 0; number < 60; number++) {
      used(line, "d" + number, 10, STEP, number);
    }
    UUID dearer = pricedAt("0.002");
    List<String> before = hashes();

    Answer compared = settled(planned(wish(line, dearer, true)));

    assertThat(compared.text("state")).isEqualTo("COMPARED");
    assertThat(compared.body().get("charges").asInt()).isPositive();
    assertThat(hashes()).isEqualTo(before);
    assertThat(sent("charge.reversed")).isEmpty();
    assertThat(approved(compared).problem()).isEqualTo("rerating.not-waiting");

    Answer done = rerated(line, dearer);

    assertThat(done.text("newSum")).isEqualTo(compared.text("newSum"));
    assertThat(done.text("unfundedUnits")).isEqualTo(compared.text("unfundedUnits"));
    assertThat(hashes()).isNotEqualTo(before);
    everythingAddsUp();
  }

  private List<String> hashes() {
    return owner()
        .queryForList(
            """
            select name || ' ' || md5(query_to_xml(
                     format(
                       'select to_jsonb(t) as row from %I t where tenant_id = %L order by to_jsonb(t)::text',
                       name, cast(? as text)),
                     true, false, '')::text)
              from unnest(cast(? as text[])) as name
             order by name
            """,
            String.class, operator.toString(), TABLES.toArray(String[]::new));
  }
}
