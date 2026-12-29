package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.Records;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
@ConditionalOnBooleanProperty("chargeline.records.enabled")
class RecordConsumer implements EventConsumer {

  private final Records records;
  private final int lanes;

  RecordConsumer(Records records, @Value("${chargeline.records.lanes}") int lanes) {
    this.records = records;
    this.lanes = lanes;
  }

  @Override
  public String name() {
    return "charging-records";
  }

  @Override
  public List<String> topics() {
    return List.of("mediation.usage.v1");
  }

  @Override
  public boolean strict() {
    return true;
  }

  @Override
  public int lanes() {
    return lanes;
  }

  @Override
  public void handle(List<Envelope> events) {
    List<Records.Fact> facts =
        events.stream()
            .filter(event -> event.type().equals("usage.normalized"))
            .map(event -> event.as(Records.Fact.class))
            .toList();
    if (!facts.isEmpty()) {
      records.take(facts);
    }
  }
}
