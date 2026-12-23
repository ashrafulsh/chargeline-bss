package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.NewNotice;
import dev.chargeline.commerce.adapter.generated.Notice;
import dev.chargeline.commerce.adapter.generated.NoticeId;
import dev.chargeline.commerce.adapter.generated.NoticesApi;
import dev.chargeline.commerce.application.NoticeBoard;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class NoticeController implements NoticesApi {

  private final NoticeBoard board;

  NoticeController(NoticeBoard board) {
    this.board = board;
  }

  @Override
  @RequiresPermission(Permission.DASHBOARD_USE)
  public ResponseEntity<List<Notice>> listNotices() {
    return ResponseEntity.ok(
        board.newest().stream()
            .map(
                posted ->
                    new Notice(
                        posted.notice().id(),
                        posted.notice().body(),
                        posted.notice().createdAt(),
                        posted.delivered()))
            .toList());
  }

  @Override
  @RequiresPermission(Permission.DASHBOARD_USE)
  public ResponseEntity<NoticeId> postNotice(NewNotice notice) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(new NoticeId(board.post(notice.getBody())));
  }
}
