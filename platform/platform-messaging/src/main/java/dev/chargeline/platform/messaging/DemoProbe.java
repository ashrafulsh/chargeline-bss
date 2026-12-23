package dev.chargeline.platform.messaging;

import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Problems;
import dev.chargeline.platform.web.TenantDirectory;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Profile("demo")
@Configuration(proxyBeanMethods = false)
class DemoProbe {

  static final String NAME = "probe";

  private static final int MOST_FAILURES = 1000;

  record Probe(String destination, String label, int failures) {}

  record Content(String label, int failures) {}

  record Sent(UUID id) {}

  @Bean
  EventTopic probeTopic(@Value("${spring.application.name}") String service) {
    return EventTopic.kept(service + ".probe.v1", Duration.ofDays(1));
  }

  @Bean
  JobQueue probeQueue(@Value("${spring.application.name}") String service) {
    return new JobQueue(service + ".probe", Duration.ofSeconds(1), Duration.ofSeconds(4), 3);
  }

  @Bean
  Refusals probeRefusals() {
    return new Refusals();
  }

  @Bean
  EventConsumer probeConsumer(EventTopic probeTopic, Refusals refusals) {
    return new EventConsumer() {
      @Override
      public String name() {
        return NAME;
      }

      @Override
      public List<String> topics() {
        return List.of(probeTopic.name());
      }

      @Override
      public void handle(List<Envelope> events) {
        events.forEach(refusals::refuseAsAsked);
      }
    };
  }

  @Bean
  JobWorker probeWorker(JobQueue probeQueue, Refusals refusals, Inbox inbox) {
    return new JobWorker() {
      @Override
      public JobQueue queue() {
        return probeQueue;
      }

      @Override
      public void handle(Envelope job) {
        inbox.once(probeQueue.name(), job.id(), () -> refusals.refuseAsAsked(job));
      }
    };
  }

  static final class Refusals {

    private final Map<UUID, Integer> tries = new ConcurrentHashMap<>();

    void refuseAsAsked(Envelope message) {
      if (tries.merge(message.id(), 1, Integer::sum) <= message.as(Content.class).failures()) {
        throw new IllegalStateException("the probe was asked to fail");
      }
      tries.remove(message.id());
    }
  }

  @Profile("demo")
  @RestController
  @TenantSource(Kind.PLATFORM)
  @RequestMapping("/api/${spring.application.name}/v1/ops/probes")
  static class Controller {

    private final Outbox outbox;
    private final Audit audit;
    private final TransactionTemplate transaction;
    private final TenantDirectory tenants;
    private final EventTopic topic;
    private final JobQueue queue;

    Controller(
        Outbox outbox,
        Audit audit,
        TransactionTemplate transaction,
        TenantDirectory tenants,
        EventTopic probeTopic,
        JobQueue probeQueue) {
      this.outbox = outbox;
      this.audit = audit;
      this.transaction = transaction;
      this.tenants = tenants;
      this.topic = probeTopic;
      this.queue = probeQueue;
    }

    @RequiresPermission(Permission.OPS_DEADLETTER)
    @PostMapping
    ResponseEntity<Sent> send(@RequestBody Probe probe) {
      if (probe.label() == null || probe.failures() < 0 || probe.failures() > MOST_FAILURES) {
        throw Problems.refusal(
            HttpStatus.BAD_REQUEST, "probe-invalid", "Give a label and 0 to 1000 failures.");
      }
      UUID tenant =
          tenants
              .after(new UUID(0, 0))
              .orElseThrow(
                  () ->
                      Problems.refusal(
                          HttpStatus.CONFLICT, "tenant-missing", "There is no operator yet."));
      Message message =
          new Message(NAME, "platform.probe", 1, new Content(probe.label(), probe.failures()));
      UUID sent =
          TenantContext.call(
              tenant,
              () ->
                  transaction.execute(
                      status -> {
                        UUID id = write(probe.destination(), message).getFirst();
                        audit.record(
                            Change.of("probe.send", "message", id.toString())
                                .to(
                                    Map.of(
                                        "destination", probe.destination(),
                                        "label", probe.label(),
                                        "failures", probe.failures())));
                        return id;
                      }));
      return ResponseEntity.accepted().body(new Sent(sent));
    }

    private List<UUID> write(String destination, Message message) {
      return switch (destination) {
        case KafkaBroker.DESTINATION -> outbox.publish(topic, List.of(message));
        case RabbitBroker.DESTINATION -> outbox.enqueue(queue, List.of(message));
        case null, default ->
            throw Problems.refusal(
                HttpStatus.BAD_REQUEST, "destination-unknown", "Send to kafka or rabbit.");
      };
    }
  }
}
