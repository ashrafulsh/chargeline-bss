package dev.chargeline.platform.messaging;

import static dev.chargeline.platform.messaging.Effects.message;
import static dev.chargeline.platform.messaging.Effects.numbered;
import static dev.chargeline.platform.messaging.ProbeApplication.FACTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.TestIdentity;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class OutboxAtomicityIT extends MessagingTest {

  @Test
  void aChangeThatFailsLeavesNoRowAndNoEvent() {
    String key = freshKey();

    assertThatThrownBy(
            () ->
                effects.inTenant(
                    () -> {
                      outbox.publish(FACTS, numbered(key, 3));
                      throw new IllegalStateException("the change failed");
                    }))
        .hasMessage("the change failed");
    publish(FACTS, List.of(message(key, 99, 0)));

    await().atMost(PATIENCE).until(() -> !effects.numbers("recorder", key).isEmpty());
    assertThat(effects.numbers("recorder", key)).containsExactly(99);
    assertThat(rows(key)).isOne();
  }

  @Test
  void eventsOfOneKeyArriveInOrder() {
    String key = freshKey();

    publish(FACTS, numbered(key, 1200));

    await().atMost(PATIENCE).until(() -> effects.numbers("recorder", key).size() == 1200);
    assertThat(effects.numbers("recorder", key))
        .containsExactlyElementsOf(IntStream.range(0, 1200).boxed().toList());
  }

  @Test
  void nothingIsWrittenOutsideATransactionOrWithoutATenant() {
    String key = freshKey();

    assertThatThrownBy(
            () ->
                TenantContext.call(
                    TestIdentity.LARKFIELD, () -> outbox.publish(FACTS, numbered(key, 1))))
        .hasMessageContaining("transaction");
    assertThat(rows(key)).isZero();
  }

  @Test
  void aPayloadAboveTheLimitIsRefusedWhenItIsWritten() {
    String key = freshKey();
    Message large = new Message(key, "fact.noted", 1, "x".repeat(2 * 1024 * 1024));

    assertThatThrownBy(() -> publish(FACTS, List.of(large))).hasMessageContaining("256 KiB");
    assertThat(rows(key)).isZero();
  }

  @Test
  void aTopicNobodyDeclaredIsRefusedWhenItIsWritten() {
    EventTopic unknown = EventTopic.kept("commerce.unknown.v1", Duration.ofDays(1));

    assertThatThrownBy(() -> publish(unknown, numbered(freshKey(), 1)))
        .hasMessageContaining("commerce.unknown.v1");
  }

  private long rows(String key) {
    return database
        .sql("select count(*) from outbox_event where event_key = ?")
        .param(key)
        .query(Long.class)
        .single();
  }
}
