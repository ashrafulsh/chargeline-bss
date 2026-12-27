package dev.chargeline.sandbox.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.sandbox.application.Notifications;
import dev.chargeline.sandbox.application.Notifications.Heard;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/smf")
@TenantSource(TenantSource.Kind.NONE)
class NotifyController {

  record Notice(String notificationType) {}

  record Notices(List<Heard> items) {}

  private final Notifications notifications;

  NotifyController(Notifications notifications) {
    this.notifications = notifications;
  }

  @PostMapping("/notify")
  ResponseEntity<Void> hear(
      @RequestParam(defaultValue = "netsim") String client, @RequestBody Notice notice) {
    if (notice.notificationType() == null) {
      return ResponseEntity.badRequest().build();
    }
    return ResponseEntity.status(
            notifications.hear(client, notice.notificationType())
                ? HttpStatus.NO_CONTENT
                : HttpStatus.NOT_FOUND)
        .build();
  }

  @GetMapping("/notifications")
  Notices newestFirst() {
    return new Notices(notifications.newestFirst());
  }
}
