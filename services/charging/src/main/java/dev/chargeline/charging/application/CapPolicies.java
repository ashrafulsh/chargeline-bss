package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.CapPolicy;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.Rounds;
import dev.chargeline.rating.RatingGroup;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class CapPolicies {

  private static final List<CapPolicy> DEFAULTS =
      List.of(
          new CapPolicy(
              "ROAMING",
              List.of(RatingGroup.ROAMING_DATA.code()),
              new BigDecimal("50.00"),
              new BigDecimal("0.8"),
              new BigDecimal("100.00")));

  private final Rounds rounds;
  private final JdbcClient database;
  private final TransactionTemplate transaction;

  CapPolicies(Rounds rounds, JdbcClient database, TransactionTemplate transaction) {
    this.rounds = rounds;
    this.database = database;
    this.transaction = transaction;
  }

  public void work() {
    rounds.<CapPolicy>work("cap policies", after -> transaction.execute(status -> kept()));
  }

  private CapPolicy kept() {
    all();
    return null;
  }

  List<CapPolicy> all() {
    List<CapPolicy> found = read();
    if (!found.isEmpty()) {
      return found;
    }
    addDefaults();
    return read();
  }

  private List<CapPolicy> read() {
    return List.of(
        Json.MAPPER.readValue(
            database
                .sql(
                    """
                    select coalesce(jsonb_agg(jsonb_build_object(
                             'code', code, 'ratingGroups', to_jsonb(rating_groups),
                             'defaultAmount', default_amount::text, 'warnRatio', warn_ratio::text,
                             'extraNoticeAmount', extra_notice_amount::text) order by code), '[]')
                      from cap_policy
                    """)
                .query(String.class)
                .single(),
            CapPolicy[].class));
  }

  private void addDefaults() {
    database
        .sql(
            """
            insert into cap_policy (tenant_id, code, rating_groups, default_amount, warn_ratio,
              extra_notice_amount)
            select ?, p.code, array(select jsonb_array_elements_text(p."ratingGroups")::int),
                   p."defaultAmount", p."warnRatio", p."extraNoticeAmount"
              from jsonb_to_recordset(cast(? as jsonb)) as p (
                code text, "ratingGroups" jsonb, "defaultAmount" numeric, "warnRatio" numeric,
                "extraNoticeAmount" numeric)
            on conflict do nothing
            """)
        .params(TenantContext.require(), Json.text(DEFAULTS))
        .update();
  }
}
