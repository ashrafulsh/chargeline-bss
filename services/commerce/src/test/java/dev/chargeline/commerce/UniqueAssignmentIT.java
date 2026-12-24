package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DuplicateKeyException;

class UniqueAssignmentIT extends LineTest {

  private static final String COPY =
      """
      insert into subscription (id, tenant_id, row_version, billing_account_id, customer_id, state,
                                msisdn_id, sim_card_id, access_ref, created_at, terminated_at)
      select uuidv7(), tenant_id, 1, billing_account_id, customer_id, 'PENDING_ACTIVE',
             %s, %s, access_ref, now(), null
        from subscription where id = ?::uuid
      """;

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "msisdn_id | (select id from sim_card where tenant_id = subscription.tenant_id and state = 'AVAILABLE' limit 1) | subscription_one_number",
        "(select id from msisdn where tenant_id = subscription.tenant_id and state = 'AVAILABLE' limit 1) | sim_card_id | subscription_one_sim"
      })
  void theDatabaseItselfRefusesASecondLiveLine(String number, String card, String index) {
    Answer line = line();

    assertThatThrownBy(() -> owner().update(COPY.formatted(number, card), line.id()))
        .isInstanceOf(DuplicateKeyException.class)
        .hasMessageContaining(index);
  }

  @Test
  void afterTheEndTheNumberIsFreeForAnotherLine() {
    Answer line = act(line(), "terminate", "{}");

    assertThat(owner().update(COPY.formatted("msisdn_id", "sim_card_id"), line.id())).isEqualTo(1);
  }
}
