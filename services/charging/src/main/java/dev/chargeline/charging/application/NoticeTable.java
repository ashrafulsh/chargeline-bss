package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Notice;
import dev.chargeline.platform.core.TenantContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class NoticeTable {

  enum State {
    WAITING,
    TOLD,
    UNKNOWN,
    REFUSED,
    UNHEARD,
    NEEDLESS
  }

  record Open(UUID id, UUID accountId, UUID lineId, String clientId, boolean canBeTold) {}

  record Asked(UUID id, Open session, Notice reason) {}

  record Waiting(
      UUID id,
      UUID sessionId,
      Notice reason,
      int tries,
      boolean open,
      String clientId,
      String notifyUri,
      String notifyPrefix) {}

  private static final String OPEN =
      """
      select s.id, s.account_id, s.subscription_id as line_id, s.client_id, s.notify_uri is not null as can_be_told
        from charging_session s
       where s.state = 'OPEN'
      """;

  private final JdbcClient database;

  NoticeTable(JdbcClient database) {
    this.database = database;
  }

  List<Open> ofLines(Collection<UUID> accounts, Collection<UUID> lines) {
    return database
        .sql(OPEN + " and s.account_id = any(?) and s.subscription_id = any(?) order by s.id")
        .params(ids(accounts), ids(lines))
        .query(Open.class)
        .list();
  }

  List<Open> ofAccounts(Collection<UUID> accounts) {
    return database
        .sql(OPEN + " and s.account_id = any(?) order by s.id")
        .param(ids(accounts))
        .query(Open.class)
        .list();
  }

  List<Open> thatRanOut(UUID account) {
    return database
        .sql(
            OPEN
                + """
                   and s.account_id = any(?)
                   and exists (
                     select
                       from (
                         select distinct on (g ->> 'ratingGroup') g
                           from charging_operation o
                          cross join lateral jsonb_array_elements(o.body -> 'groups') as g
                          where o.session_id = s.id
                          order by g ->> 'ratingGroup', o.seq desc) latest
                      where (g -> 'quota' ->> 'last')::boolean
                         or g ->> 'code' = 'QUOTA_LIMIT_REACHED')
                   order by s.id
                """)
        .param(ids(List.of(account)))
        .query(Open.class)
        .list();
  }

  private static UUID[] ids(Collection<UUID> ids) {
    return ids.toArray(UUID[]::new);
  }

  void add(List<Asked> asked, Instant now) {
    database
        .sql(
            """
            insert into session_notice (id, tenant_id, session_id, kind, reason, asked_at)
            select one.id, ?, one.session_id, one.kind, one.reason, ?
              from unnest(?, ?, ?, ?) as one (id, session_id, kind, reason)
            """)
        .params(
            TenantContext.require(),
            Timestamp.from(now),
            asked.stream().map(Asked::id).toArray(UUID[]::new),
            asked.stream().map(one -> one.session().id()).toArray(UUID[]::new),
            asked.stream().map(one -> one.reason().kind().name()).toArray(String[]::new),
            asked.stream().map(one -> one.reason().name()).toArray(String[]::new))
        .update();
  }

  Optional<Waiting> waiting(UUID id) {
    return database
        .sql(
            """
            select n.id, n.session_id, n.reason, n.tries, s.state = 'OPEN' as open, s.client_id,
                   s.notify_uri, c.notify_prefix
              from session_notice n
              join charging_session s on s.id = n.session_id
              left join lateral network_client(s.client_id) c on c.tenant_id = n.tenant_id
             where n.id = ? and n.state = 'WAITING'
            """)
        .param(id)
        .query(Waiting.class)
        .optional();
  }

  void close(UUID id, State state) {
    database
        .sql("update session_notice set state = ? where id = ? and state = 'WAITING'")
        .params(state.name(), id)
        .update();
  }

  void save(UUID id, State state, int tries, Integer status, Instant now) {
    database
        .sql(
            """
            update session_notice set state = ?, tries = ?, last_status = ?, last_try_at = ?
             where id = ? and state = 'WAITING'
            """)
        .params(state.name(), tries, status, Timestamp.from(now), id)
        .update();
  }
}
