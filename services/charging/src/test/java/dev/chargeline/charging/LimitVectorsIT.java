package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class LimitVectorsIT extends NetworkTest {

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void theCapEndsTheGrantAndTheCreditLimitHoldsTheSame() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    cap(line, "49.90");
    used(line, "CREDIT", "60.00");

    Reply created = asksForRoaming(line);

    assertThat(granted(created)).isEqualTo(5_120_000);
    assertThat(group(created).at("/finalUnitIndication/finalUnitAction").asString())
        .isEqualTo("TERMINATE");
    assertThat(limit(line, "CAP")).isEqualTo("49.900000 0.100000");
    assertThat(limit(line, "CREDIT")).isEqualTo("60.000000 0.100000");
    everythingAddsUp();
  }

  @Test
  void theCapCountsNetAndTheWalletGross() {
    UUID line = lineWith("0.00", 1, false, "0.05");
    cap(line, "0");

    Reply created = asksForRoaming(line);

    assertThat(granted(created)).isEqualTo(2_048_000);
    assertThat(purse(line)).isEqualTo("0.050000 0.000000 0.048000");
    assertThat(limit(line, "CAP")).isEqualTo("0.000000 0.040000");
    everythingAddsUp();
  }

  @Test
  void useThatHappenedGoesPastTheCreditLimitAndIsBilled() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    used(line, "CREDIT", "199.999");
    Reply created = open(line);

    Reply released = release(created, using(report(2), 10, 1, 2 * MIB));
    Reply next =
        send(
            BASE,
            withId(asking(report(1), 10), 4712L).put("subscriberIdentifier", subscriber(line)));

    assertThat(released.status()).isEqualTo(204);
    assertThat(next.status()).isEqualTo(403);
    assertThat(next.cause()).isEqualTo("QUOTA_LIMIT_REACHED");
    JsonNode charge = sent("charge.recorded").getLast();
    assertThat(charge.get("net").asString()).isEqualTo("0.011000");
    assertThat(limit(line, "CREDIT")).isEqualTo("200.010000 0.000000");
    assertThat(unfunded()).isEmpty();
    everythingAddsUp();
  }

  private Reply asksForRoaming(UUID line) {
    Reply created = send(BASE, asking(report(1), 20).put("subscriberIdentifier", subscriber(line)));
    assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
    return created;
  }

  private void cap(UUID line, String used) {
    UUID bucket = UUID.randomUUID();
    owner()
        .update(
            """
            insert into bucket (id, tenant_id, account_id, subscription_id, role, kind, unit,
              rating_groups, granted, priority, valid_from, valid_to, source, source_ref)
            values (?, ?, ?, ?, 'LIMIT', 'CAP', 'MONEY', '{20}', 50, 10,
              '2026-12-31T23:00:00Z', '2027-01-31T23:00:00Z', 'ACCOUNT', ?)
            """,
            bucket,
            operator,
            accountOf(line),
            line,
            "cap of " + line);
    owner()
        .update(
            """
            insert into balance_entry (tenant_id, bucket_id, kind, d_granted, ref_type, ref_id)
            values (?, ?, 'LIMIT', 50, 'BUCKET', ?)
            """,
            operator,
            bucket,
            bucket.toString());
    used(line, "CAP", used);
  }

  private void used(UUID line, String kind, String amount) {
    owner()
        .update(
            """
            with changed as (
              update bucket set used = used + ?::numeric where account_id = ? and kind = ?
              returning tenant_id, id)
            insert into balance_entry (tenant_id, bucket_id, kind, d_used, ref_type, ref_id)
            select tenant_id, id, 'SETTLE', ?::numeric, 'CHARGE', gen_random_uuid()::text
              from changed
            """,
            amount,
            accountOf(line),
            kind,
            amount);
  }

  private String limit(UUID line, String kind) {
    return owner()
        .queryForObject(
            "select used || ' ' || reserved from bucket where account_id = ? and kind = ?",
            String.class,
            accountOf(line),
            kind);
  }
}
