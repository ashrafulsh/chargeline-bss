package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.TestIdentity;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("demo")
class DemoLinesIT extends LineTest {

  @Test
  void theCustomersOfTheStoryHaveTheirLinesAndNumbersAreLeft() {
    has(
        TestIdentity.LARKFIELD,
        "LK-100001 LK-POST-20 1",
        "LK-100002 LK-PRE-10 1",
        "LK-100003 LK-LINE-10 2",
        "LK-100003 LK-POST-35 1",
        "LK-100004 LK-POST-20 1",
        "LK-100005 LK-POST-20 1",
        "LK-200001 LK-BB-250 1",
        "LK-200001 LK-POST-20 7",
        "LK-200001 LK-POST-35 4",
        "LK-200002 LK-BB-250 1",
        "LK-200002 LK-POST-20 4",
        "LK-200002 LK-POST-35 3",
        "LK-200003 LK-BB-250 1",
        "LK-200003 LK-POST-20 2",
        "LK-200003 LK-POST-35 2");
    assertThat(
            text(
                """
                select k.supi from subscription s
                  join sim_card k on k.id = s.sim_card_id
                  join msisdn n on n.id = s.msisdn_id
                 where n.number = '+9995550100'
                """))
        .containsExactly("imsi-001010000000001");
    assertThat(
            text(
                """
                select a.number || ' ' || f.code || ' ' || f.state from fallout_case f
                  join product_order r on r.id = f.order_id
                  join billing_account a on a.id = r.billing_account_id
                """))
        .containsExactly("LK-100006 NET-409-NUMBER OPEN");
    has(TestIdentity.QUILLON, "QW-100001 QW-UNL-25 1");
  }

  private void has(UUID tenant, String... expected) {
    operator = tenant;
    await()
        .atMost(Duration.ofSeconds(60))
        .untilAsserted(
            () ->
                assertThat(
                        text(
                            """
                            select a.number || ' ' || o.code || ' ' || count(*)
                              from subscription s
                              join billing_account a on a.id = s.billing_account_id
                              join subscription_item i on i.subscription_id = s.id
                              join offering_version v on v.id = i.offering_version_id
                              join product_offering o on o.id = v.offering_id
                             where s.state = 'ACTIVE'
                             group by a.number, o.code
                             order by a.number, o.code
                            """))
                    .isEqualTo(List.of(expected)));
    assertThat(count("select count(*) from msisdn where state = 'AVAILABLE'")).isGreaterThan(500);
  }

  private List<String> text(String sql) {
    return inside(() -> database.sql(sql).query(String.class).list());
  }
}
