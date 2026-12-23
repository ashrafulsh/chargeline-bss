package dev.chargeline.fixture.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;

public class ListenersWithoutSource {

  @TenantSource(Kind.MESSAGE)
  @KafkaListener(topics = "declared")
  void declared() {}

  @Scheduled(fixedDelay = 1000)
  void forgotten() {}
}
