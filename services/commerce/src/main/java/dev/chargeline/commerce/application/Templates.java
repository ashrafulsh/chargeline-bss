package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.MessageTypes.Text;
import dev.chargeline.commerce.application.MessageTypes.Type;
import dev.chargeline.commerce.domain.MessageChannel;
import dev.chargeline.commerce.domain.MessageText;
import dev.chargeline.commerce.domain.TemplateRefused;
import dev.chargeline.commerce.domain.TemplateRefused.Reason;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Templates {

  public record Template(
      UUID id,
      int version,
      String type,
      MessageChannel channel,
      String language,
      String subject,
      String body,
      boolean urgent,
      boolean noDailyLimit,
      Instant createdAt) {

    private Template next(String newSubject, String newBody, Instant now) {
      return new Template(
          id, version + 1, type, channel, language, newSubject, newBody, urgent, noDailyLimit, now);
    }

    private Map<String, String> texts() {
      Map<String, String> texts = new HashMap<>();
      texts.put("type", type);
      texts.put("channel", channel.name());
      texts.put("subject", subject);
      texts.put("body", body);
      return texts;
    }
  }

  public record Shown(String subject, String body) {}

  static final String LANGUAGE = "en";
  private static final String SUBJECT = "notification-template";

  private final TemplateTable table;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Clock clock;

  Templates(TemplateTable table, TransactionTemplate transaction, Audit audit, Clock clock) {
    this.table = table;
    this.transaction = transaction;
    this.audit = audit;
    this.clock = clock;
  }

  public List<Template> all() {
    return transaction.execute(status -> active());
  }

  public Collection<Type> types() {
    return MessageTypes.all();
  }

  public Template create(String type, MessageChannel channel, String subject, String body) {
    Type known = MessageTypes.known(type);
    Shown tidy = checked(known, channel, subject, body);
    return transaction.execute(
        status -> {
          active();
          Template first = first(known, channel, tidy.subject(), tidy.body());
          if (table.insert(List.of(first), first.createdAt()) == 0) {
            throw new TemplateRefused(Reason.EXISTS);
          }
          audit.record(
              Change.of("notification-template.create", SUBJECT, first.id().toString())
                  .to(first.texts()));
          return first;
        });
  }

  public Template change(UUID id, long version, String subject, String body) {
    return transaction.execute(
        status -> {
          Template before =
              table
                  .oneToChange(id)
                  .orElseThrow(
                      () ->
                          new TemplateRefused(
                              table.one(id).isPresent() ? Reason.CHANGED : Reason.UNKNOWN));
          if (before.version() != version) {
            throw new TemplateRefused(Reason.CHANGED);
          }
          Shown tidy = checked(MessageTypes.known(before.type()), before.channel(), subject, body);
          Template after = before.next(tidy.subject(), tidy.body(), clock.instant());
          table.retire(id);
          table.insert(List.of(after), after.createdAt());
          audit.record(
              Change.of("notification-template.change", SUBJECT, id.toString())
                  .from(before.texts())
                  .to(after.texts()));
          return after;
        });
  }

  public Shown preview(UUID id, String subject, String body) {
    Template template =
        transaction.execute(
            status -> table.one(id).orElseThrow(() -> new TemplateRefused(Reason.UNKNOWN)));
    Type type = MessageTypes.known(template.type());
    Shown tidy = checked(type, template.channel(), subject, body);
    return new Shown(
        tidy.subject() == null ? null : MessageText.rendered(tidy.subject(), type.samples()),
        MessageText.rendered(tidy.body(), type.samples()));
  }

  List<Template> active() {
    List<Template> found = table.active();
    List<Text> missing =
        MessageTypes.firstTexts().stream()
            .filter(
                text ->
                    found.stream()
                        .noneMatch(
                            template ->
                                template.type().equals(text.type())
                                    && template.channel() == text.channel()
                                    && template.language().equals(LANGUAGE)))
            .toList();
    if (missing.isEmpty()) {
      return found;
    }
    table.insert(
        missing.stream()
            .map(
                text ->
                    first(
                        MessageTypes.known(text.type()),
                        text.channel(),
                        text.subject(),
                        text.body()))
            .toList(),
        clock.instant());
    return table.active();
  }

  private Template first(Type type, MessageChannel channel, String subject, String body) {
    Instant now = clock.instant();
    return new Template(
        Uuid7.at(now),
        1,
        type.type(),
        channel,
        LANGUAGE,
        subject,
        body,
        type.urgent(),
        type.noDailyLimit(),
        now);
  }

  private static Shown checked(Type type, MessageChannel channel, String subject, String body) {
    String tidySubject = subject == null || subject.isEmpty() ? null : subject.strip();
    String tidyBody = body.replace("\r\n", "\n").strip();
    MessageText.check(channel, tidySubject, tidyBody, type.samples().keySet());
    return new Shown(tidySubject, tidyBody);
  }
}
