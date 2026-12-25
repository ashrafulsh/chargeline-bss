package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.commerce.application.LineKeeper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class OrderKeeperIT extends OrderTest {

  @Autowired private LineKeeper keeper;

  @Test
  void aDraftNobodyTouchesForAWeekIsDeletedAndItsNumberIsFree() {
    ordered(newLineOf(field20));
    Answer left = items(draft(account), newLineOf(field20));
    itIs("2027-01-12T09:00:00Z");
    Answer touched = items(draft(account), newLineOf(field20));
    itIs("2027-01-17T08:59:59Z");
    keeper.work();
    assertThat(readOrder(left).status()).isEqualTo(200);
    assertThat(count("select count(*) from msisdn where state = 'AVAILABLE'")).isEqualTo(4);
    assertThat(count("select count(*) from sim_card where state = 'AVAILABLE'")).isEqualTo(4);

    itIs("2027-01-17T09:00:01Z");
    keeper.work();

    assertThat(readOrder(left).status()).isEqualTo(404);
    assertThat(readOrder(touched).status()).isEqualTo(200);
    assertThat(count("select count(*) from product_order")).isEqualTo(2);
  }
}
