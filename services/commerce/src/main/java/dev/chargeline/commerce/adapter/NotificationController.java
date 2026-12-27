package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.NewNotificationTemplate;
import dev.chargeline.commerce.adapter.generated.Notification;
import dev.chargeline.commerce.adapter.generated.NotificationChannel;
import dev.chargeline.commerce.adapter.generated.NotificationPage;
import dev.chargeline.commerce.adapter.generated.NotificationPlaceholder;
import dev.chargeline.commerce.adapter.generated.NotificationReason;
import dev.chargeline.commerce.adapter.generated.NotificationState;
import dev.chargeline.commerce.adapter.generated.NotificationTemplate;
import dev.chargeline.commerce.adapter.generated.NotificationTemplates;
import dev.chargeline.commerce.adapter.generated.NotificationText;
import dev.chargeline.commerce.adapter.generated.NotificationType;
import dev.chargeline.commerce.adapter.generated.NotificationsApi;
import dev.chargeline.commerce.application.MessageTypes;
import dev.chargeline.commerce.application.Notifications;
import dev.chargeline.commerce.application.Templates;
import dev.chargeline.commerce.domain.MessageChannel;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Idempotent;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class NotificationController implements NotificationsApi {

  private static final String LIST = "notifications";

  private final Notifications notifications;
  private final Templates templates;
  private final Cursors cursors;

  NotificationController(Notifications notifications, Templates templates, Cursors cursors) {
    this.notifications = notifications;
    this.templates = templates;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(value = Permission.CUSTOMER_READ, partToo = true)
  public ResponseEntity<NotificationPage> listNotifications(UUID id, Integer limit, String after) {
    int size = Cursors.size(limit);
    String list = LIST + " " + id;
    UUID last =
        cursors.read(list, after, 1).stream().findFirst().map(UUID::fromString).orElse(null);
    List<Notifications.Entry> found =
        notifications.page(id, SubscriptionController.person(), last, size + 1);
    NotificationPage page =
        new NotificationPage(
            found.stream().limit(size).map(NotificationController::entry).toList());
    return ResponseEntity.ok(
        found.size() > size
            ? page.next(cursors.after(list, found.get(size - 1).id().toString()))
            : page);
  }

  @Override
  @RequiresPermission(Permission.TEMPLATE_MANAGE)
  public ResponseEntity<NotificationTemplates> listNotificationTemplates() {
    return ResponseEntity.ok(
        new NotificationTemplates(
            templates.all().stream().map(NotificationController::template).toList(),
            templates.types().stream().map(NotificationController::type).toList()));
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.TEMPLATE_MANAGE)
  public ResponseEntity<NotificationTemplate> createNotificationTemplate(
      String idempotencyKey, NewNotificationTemplate wanted) {
    return answer(
        HttpStatus.CREATED,
        templates.create(
            wanted.getType(),
            MessageChannel.valueOf(wanted.getChannel().name()),
            wanted.getSubject(),
            wanted.getBody()));
  }

  @Override
  @RequiresPermission(Permission.TEMPLATE_MANAGE)
  public ResponseEntity<NotificationTemplate> changeNotificationTemplate(
      UUID id, NotificationText text, String ifMatch) {
    return answer(
        HttpStatus.OK,
        templates.change(id, EntityTags.version(ifMatch), text.getSubject(), text.getBody()));
  }

  @Override
  @RequiresPermission(Permission.TEMPLATE_MANAGE)
  public ResponseEntity<NotificationText> previewTemplate(UUID id, NotificationText text) {
    Templates.Shown shown = templates.preview(id, text.getSubject(), text.getBody());
    return ResponseEntity.ok(new NotificationText(shown.body()).subject(shown.subject()));
  }

  private static ResponseEntity<NotificationTemplate> answer(
      HttpStatus status, Templates.Template template) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(template.version()))
        .body(template(template));
  }

  private static NotificationTemplate template(Templates.Template template) {
    return new NotificationTemplate(
            template.id(),
            template.version(),
            template.type(),
            NotificationChannel.valueOf(template.channel().name()),
            template.language(),
            template.body(),
            template.urgent(),
            template.createdAt())
        .subject(template.subject());
  }

  private static NotificationType type(MessageTypes.Type type) {
    return new NotificationType(
        type.type(),
        type.urgent(),
        type.samples().sequencedEntrySet().stream()
            .map(sample -> new NotificationPlaceholder(sample.getKey(), sample.getValue()))
            .toList());
  }

  private static Notification entry(Notifications.Entry entry) {
    boolean isPlanned = entry.state() == Notifications.State.PLANNED;
    return new Notification(
            entry.id(),
            entry.type(),
            NotificationChannel.valueOf(entry.channel().name()),
            NotificationState.valueOf(entry.state().name()),
            entry.attempts(),
            entry.templateVersion(),
            entry.createdAt())
        .reason(entry.reason() == null ? null : NotificationReason.valueOf(entry.reason()))
        .preview(entry.preview())
        .sendAfter(isPlanned ? entry.sendAfter() : null)
        .sentAt(entry.sentAt());
  }
}
