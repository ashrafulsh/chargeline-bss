package dev.chargeline.sandbox.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.sandbox.application.Messages;
import dev.chargeline.sandbox.application.Messages.Answer;
import dev.chargeline.sandbox.application.Messages.Delivered;
import dev.chargeline.sandbox.application.Messages.Letter;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

@RestController
@RequestMapping("/messages")
@TenantSource(TenantSource.Kind.NONE)
class MessageController {

  record Accepted(String reference) {}

  record Inbox(int total, List<Delivered> items) {}

  private static final int MOST_SHOWN = 1000;
  private static final String PAGE =
      """
      <!doctype html>
      <html lang="en">
      <head>
      <meta charset="utf-8">
      <title>Demo inbox</title>
      <style>
      body { font: 16px/1.5 system-ui, sans-serif; max-width: 46rem; margin: 2rem auto; padding: 0 1rem }
      article { border-top: 1px solid #999; padding: 1rem 0 }
      h2 { font-size: 1.1rem; margin: .25rem 0 }
      p { margin: 0 }
      .text { white-space: pre-wrap; overflow-wrap: anywhere }
      </style>
      </head>
      <body>
      <h1>Demo inbox</h1>
      <p>%d messages. No real email or SMS leaves this computer.</p>
      %s
      </body>
      </html>
      """;
  private static final String MESSAGE =
      """
      <article>
      <p>%s to %s, %s</p>
      <h2>%s</h2>
      <p class="text">%s</p>
      </article>
      """;

  private final Messages messages;

  MessageController(Messages messages) {
    this.messages = messages;
  }

  @PostMapping
  ResponseEntity<Accepted> deliver(@RequestBody Letter letter) {
    if (letter.id() == null
        || letter.channel() == null
        || letter.to() == null
        || letter.body() == null) {
      return ResponseEntity.badRequest().build();
    }
    Answer answer = messages.deliver(letter);
    return switch (answer.verdict()) {
      case DELIVERED -> ResponseEntity.ok(new Accepted(answer.reference()));
      case REFUSED -> ResponseEntity.unprocessableContent().build();
      case AWAY -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    };
  }

  @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
  Inbox newestFirst(@RequestParam(defaultValue = "100") int limit) {
    return new Inbox(messages.total(), messages.newestFirst(Math.clamp(limit, 1, MOST_SHOWN)));
  }

  @GetMapping(produces = MediaType.TEXT_HTML_VALUE)
  String page() {
    return PAGE.formatted(
        messages.total(),
        messages.newestFirst(100).stream()
            .map(MessageController::shown)
            .collect(Collectors.joining()));
  }

  private static String shown(Delivered message) {
    Letter letter = message.letter();
    return MESSAGE.formatted(
        safe(letter.channel()),
        safe(letter.to()),
        message.at(),
        safe(letter.subject()),
        safe(letter.body()));
  }

  private static String safe(String text) {
    return text == null ? "" : HtmlUtils.htmlEscape(text);
  }
}
