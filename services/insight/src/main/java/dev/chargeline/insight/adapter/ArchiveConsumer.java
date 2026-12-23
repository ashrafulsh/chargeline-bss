package dev.chargeline.insight.adapter;

import dev.chargeline.insight.application.Archive;
import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
@TenantSource(Kind.MESSAGE)
class ArchiveConsumer implements EventConsumer {

  private final Archive archive;

  ArchiveConsumer(Archive archive) {
    this.archive = archive;
  }

  @Override
  public String name() {
    return "audit-archive";
  }

  @Override
  public List<String> topics() {
    return List.of(Audit.TOPIC.name());
  }

  @Override
  public boolean strict() {
    return true;
  }

  @Override
  public void handle(List<Envelope> events) {
    archive.keep(events.stream().map(event -> event.as(Recorded.class)).toList());
  }
}
