package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.Notice;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class NoticeBoard {

  public record PostedNotice(Notice notice, boolean delivered) {}

  private static final int PAGE = 100;

  private final JdbcClient database;
  private final Clock clock;

  NoticeBoard(JdbcClient database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  public UUID post(String body) {
    Notice notice = Notice.write(body, clock.instant());
    database
        .sql("insert into service_notice (id, body, created_at) values (?, ?, ?)")
        .params(notice.id(), notice.body(), Timestamp.from(notice.createdAt()))
        .update();
    return notice.id();
  }

  public List<PostedNotice> newest() {
    return database
        .sql(
            """
            select n.id, n.body, n.created_at, d.notice_id is not null as delivered
              from service_notice n
              left join notice_delivery d on d.notice_id = n.id
             order by n.id desc
             limit ?
            """)
        .param(PAGE)
        .query(
            (row, number) ->
                new PostedNotice(
                    new Notice(
                        row.getObject("id", UUID.class),
                        row.getString("body"),
                        row.getTimestamp("created_at").toInstant()),
                    row.getBoolean("delivered")))
        .list();
  }

  public List<Notice> waiting() {
    return database
        .sql(
            """
            select id, body, created_at
              from service_notice n
             where not exists (select 1 from notice_delivery d where d.notice_id = n.id)
             order by id
             limit ?
            """)
        .param(PAGE)
        .query(Notice.class)
        .list();
  }

  public void markDelivered(UUID noticeId) {
    database
        .sql(
            """
            insert into notice_delivery (notice_id, delivered_at) values (?, ?)
            on conflict (notice_id) do nothing
            """)
        .params(noticeId, Timestamp.from(clock.instant()))
        .update();
  }
}
