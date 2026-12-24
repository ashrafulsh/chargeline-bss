package dev.chargeline.platform.messaging;

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
class ProbeApplication {

  static final EventTopic LOST = EventTopic.kept("commerce.lost.v1", Duration.ofDays(1));
  static final EventTopic FACTS = EventTopic.kept("commerce.fact.v1", Duration.ofDays(1));
  static final EventTopic CHARGES = EventTopic.kept("commerce.charge.v1", Duration.ofDays(1));
  static final JobQueue WORK =
      new JobQueue("commerce.work", Duration.ofSeconds(1), Duration.ofSeconds(4), 3);

  @Bean
  InMemorySpanExporter spans() {
    return InMemorySpanExporter.create();
  }

  @Bean
  EventTopic facts() {
    return FACTS;
  }

  @Bean
  EventTopic lost() {
    return LOST;
  }

  @Bean
  EventTopic charges() {
    return CHARGES;
  }

  @Bean
  JobQueue work() {
    return WORK;
  }

  @Bean
  EventConsumer recorder(Effects effects) {
    return consumer("recorder", FACTS, false, effects);
  }

  @Bean
  EventConsumer ledger(Effects effects) {
    return consumer("ledger", CHARGES, true, effects);
  }

  @Bean
  EventConsumer view(Effects effects) {
    return new EventConsumer() {
      @Override
      public String name() {
        return "view";
      }

      @Override
      public List<String> topics() {
        return List.of(FACTS.name());
      }

      @Override
      public void handle(List<Envelope> events) {
        effects.keepNewest(events);
      }
    };
  }

  @Bean
  JobWorker worker(Effects effects, Inbox inbox) {
    return new JobWorker() {
      @Override
      public JobQueue queue() {
        return WORK;
      }

      @Override
      public void handle(Envelope job) {
        effects.refuseThePoisoned(job);
        inbox.once(WORK.name(), job.id(), () -> effects.record(WORK.name(), List.of(job)));
      }
    };
  }

  private static EventConsumer consumer(
      String name, EventTopic topic, boolean strict, Effects effects) {
    return new EventConsumer() {
      @Override
      public String name() {
        return name;
      }

      @Override
      public List<String> topics() {
        return List.of(topic.name());
      }

      @Override
      public boolean strict() {
        return strict;
      }

      @Override
      public void handle(List<Envelope> events) {
        effects.record(name, events);
        events.forEach(effects::refuseThePoisoned);
      }
    };
  }
}
