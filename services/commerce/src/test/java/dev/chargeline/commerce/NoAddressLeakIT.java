package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.node.ObjectNode;

@Import(NoAddressLeakIT.Capture.class)
@ExtendWith(OutputCaptureExtension.class)
class NoAddressLeakIT extends CustomerTest {

  private static final String NAME = "Ottilie Brackwater";

  @TestConfiguration
  static class Capture {
    @Bean
    InMemorySpanExporter captured() {
      return InMemorySpanExporter.create();
    }
  }

  @Autowired Outbox outbox;
  @Autowired InMemorySpanExporter exporter;
  @Autowired SdkTracerProvider tracing;

  @Test
  void theAddressIsInTheCallToTheProviderAndNowhereElse(CapturedOutput output) {
    String email = "o" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    String refused = "refused@example.com";
    String away = "down@example.com";
    String phone = "+9995550177";
    String good = accountOf(NAME, contact("EMAIL", email));
    String bad = accountOf("Bero Tamsin", contact("EMAIL", refused));
    String late = accountOf("Corin Vale", contact("EMAIL", away));
    String mobile = accountOf("Dela Marsh", contact("PHONE", phone));

    inside(() -> outbox.publish(BALANCES, List.of(cap(good), cap(bad), cap(late), cap(mobile))));
    await()
        .atMost(Duration.ofSeconds(60))
        .until(
            () ->
                inside(
                        () ->
                            database
                                .sql("select count(*) from notification where attempts > 0")
                                .query(Integer.class)
                                .single())
                    == 4);
    tracing.forceFlush().join(5, TimeUnit.SECONDS);

    assertThat(TestMessages.to(email)).hasSize(1);
    assertThat(TestMessages.to(phone)).hasSize(1);
    List<String> secrets = List.of(email, refused, away, phone, NAME);
    assertThat(output.getAll()).doesNotContain(secrets);
    assertThat(exporter.getFinishedSpanItems())
        .isNotEmpty()
        .noneMatch(span -> secrets.stream().anyMatch(span.toString()::contains));
    for (String table : List.of("notification", "outbox_event", "inbox_message")) {
      assertThat(owner().queryForList("select t::text from " + table + " t", String.class))
          .as(table)
          .noneMatch(row -> List.of(email, refused, away, phone).stream().anyMatch(row::contains));
    }
    assertThat(owner().queryForList("select t::text from notification t", String.class))
        .isNotEmpty()
        .noneMatch(row -> row.contains(NAME));
  }

  private String accountOf(String name, ObjectNode contact) {
    ObjectNode wanted = person(name).put("birthDate", "1990-04-12");
    wanted.putArray("contacts").add(contact);
    wanted.putObject("account").put("kind", "POSTPAID").put("cycleDay", 1);
    return customer(wanted).body().at("/accounts/0/id").asString();
  }

  private static Message cap(String account) {
    return new Message(
        account, "cap.threshold-crossed", 1, NotificationCase.cap(account, "REACHED", "50"));
  }
}
