package dev.chargeline.charging.application;

import dev.chargeline.charging.application.SessionView.Call;
import dev.chargeline.charging.application.SessionView.Detail;
import dev.chargeline.charging.application.SessionView.Told;
import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.charging.domain.Notice;
import dev.chargeline.charging.domain.SessionScene.State;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SessionScreen {

  public record Place(Instant openedAt, UUID id) {}

  private static final int MOST_CALLS = 100;
  private static final int MOST_NOTICES = 20;
  private static final String AFTER_THE_LAST = "9999-12-31T00:00:00Z";
  private static final String VIEW =
      """
      select jsonb_build_object(
               'id', s.id, 'accountId', s.account_id, 'customerId', a.customer_id,
               'subscriptionId', s.subscription_id, 'line', coalesce(l.msisdn, l.access_ref),
               'currency', a.currency, 'state', s.state, 'chargingId', s.charging_id,
               'openedAt', s.opened_at, 'lastRequestAt', s.last_request_at,
               'closedAt', s.closed_at,
               'expiresAt', case when s.state = 'OPEN' then s.expires_at end,
               'abortReason', s.abort_reason, 'anomalies', to_jsonb(s.anomalies), 'usage', (
                 select coalesce(jsonb_agg(jsonb_build_object(
                          'ratingGroup', u.rating_group, 'used', u.used, 'cost', u.cost::text)
                          order by u.rating_group), '[]')
                   from (
                     select m.rating_group, sum(m.online_units)::bigint as used,
                            sum(coalesce(c.gross, 0))::numeric(19, 6) as cost
                       from (
                         select id, rating_group, online_units from usage_match
                          where live_session_id = s.id and kind = 'SESSION'
                         union all
                         select id, rating_group, online_units from usage_match
                          where live_session_id = s.id and kind = 'EVENT') m
                       left join lateral (
                         select sum(gross) as gross from charge where match_id = m.id) c on true
                      group by m.rating_group) u))
        from charging_session s
        join charging_account a on a.id = s.account_id
        join charged_subscription l on l.id = s.subscription_id
      """;

  private final BalanceBook book;
  private final JdbcClient database;
  private final TransactionTemplate transaction;

  SessionScreen(BalanceBook book, JdbcClient database, TransactionTemplate transaction) {
    this.book = book;
    this.database = database;
    this.transaction = transaction;
  }

  public List<SessionView> sessions(
      UUID account, UUID customer, State state, Place last, int size) {
    return transaction.execute(
        status -> {
          book.look(account)
              .filter(found -> customer == null || customer.equals(found.customerId()))
              .orElseThrow(() -> new ChargingRefused(Reason.ACCOUNT_UNKNOWN));
          return database
              .sql(
                  VIEW
                      + """
                       where s.account_id = :account
                         and s.opened_at <= cast(:opened as timestamptz)
                         and (s.opened_at < cast(:opened as timestamptz) or s.id > :last)
                         and (cast(:state as text) is null or s.state = :state)
                       order by s.opened_at desc, s.id
                       limit :size
                      """)
              .param("account", account)
              .param("opened", last == null ? AFTER_THE_LAST : last.openedAt().toString())
              .param("last", last == null ? new UUID(0, 0) : last.id())
              .param("state", state == null ? null : state.name())
              .param("size", size)
              .query(String.class)
              .list()
              .stream()
              .map(row -> Json.MAPPER.readValue(row, SessionView.class))
              .toList();
        });
  }

  public Detail session(UUID id, UUID customer) {
    return transaction.execute(
        status -> {
          SessionView session =
              database
                  .sql(VIEW + " where s.id = :id")
                  .param("id", id)
                  .query(String.class)
                  .optional()
                  .map(row -> Json.MAPPER.readValue(row, SessionView.class))
                  .filter(found -> customer == null || customer.equals(found.customerId()))
                  .orElseThrow(() -> new ChargingRefused(Reason.SESSION_UNKNOWN));
          return new Detail(session, calls(id), notices(id));
        });
  }

  private List<Told> notices(UUID session) {
    return database
        .sql(
            """
            select reason, state, asked_at, tries, last_try_at, last_status
              from session_notice
             where session_id = ?
             order by asked_at desc, id desc
             limit ?
            """)
        .params(session, MOST_NOTICES)
        .query(
            (row, number) ->
                new Told(
                    Notice.valueOf(row.getString("reason")),
                    row.getString("state"),
                    row.getTimestamp("asked_at").toInstant(),
                    row.getInt("tries"),
                    instant(row.getTimestamp("last_try_at")),
                    row.getObject("last_status", Integer.class)))
        .list();
  }

  private static Instant instant(Timestamp time) {
    return time == null ? null : time.toInstant();
  }

  private List<Call> calls(UUID session) {
    return database
        .sql(
            """
            select jsonb_build_object('sequence', seq, 'kind', kind, 'at', at, 'status', status,
                     'verdict', body)
              from charging_operation
             where session_id = ?
             order by seq desc, kind
             limit ?
            """)
        .params(session, MOST_CALLS)
        .query(String.class)
        .list()
        .stream()
        .map(row -> Json.MAPPER.readValue(row, Call.class))
        .toList();
  }
}
