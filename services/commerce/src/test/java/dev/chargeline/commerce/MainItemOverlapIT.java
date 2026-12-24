package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class MainItemOverlapIT extends LineTest {

  private static final String SECOND =
      """
      insert into subscription_item (id, tenant_id, subscription_id, offering_version_id, role, from_at, to_at)
      select uuidv7(), tenant_id, subscription_id, offering_version_id, ?, ?::timestamptz, ?::timestamptz
        from subscription_item where subscription_id = ?::uuid
      """;

  @Test
  void aLineHasOneMainOfferAtATime() {
    Answer line = line();

    assertThatThrownBy(() -> second(line, "MAIN", "2027-01-11T00:00:00Z", null))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("subscription_item_one_main");
    assertThat(second(line, "ADDON", "2027-01-11T00:00:00Z", null)).isEqualTo(1);
  }

  @Test
  void oneMayEndWhereTheNextOneBegins() {
    Answer line = line();

    assertThat(second(line, "MAIN", "2027-01-01T00:00:00Z", "2027-01-10T09:00:00Z")).isEqualTo(1);
  }

  private static int second(Answer line, String role, String from, String to) {
    return owner().update(SECOND, role, from, to, line.id());
  }
}
