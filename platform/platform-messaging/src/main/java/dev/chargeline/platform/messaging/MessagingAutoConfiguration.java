package dev.chargeline.platform.messaging;

import dev.chargeline.platform.web.TenantDirectory;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import org.apache.kafka.clients.admin.Admin;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(
    afterName = {
      "dev.chargeline.platform.web.TenancyAutoConfiguration",
      "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration",
      "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration",
      "org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration",
      "org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration"
    },
    beforeName = "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration")
@Import({DeadLetterController.class, DemoProbe.class})
@EnableConfigurationProperties(MessagingSettings.class)
class MessagingAutoConfiguration {

  @Bean
  ProducerListener<Object, Object> kafkaProducerListener() {
    LoggingProducerListener<Object, Object> log = new LoggingProducerListener<>();
    log.setIncludeContents(false);
    return log;
  }

  @Bean
  Traces traces(Tracer tracer, Propagator propagator) {
    return new Traces(tracer, propagator);
  }

  @Bean
  Outbox outbox(
      JdbcTemplate database,
      Clock clock,
      ObjectProvider<EventTopic> topics,
      ObjectProvider<JobQueue> queues,
      Traces traces) {
    return new Outbox(database, clock, Set.copyOf(all(topics)), Set.copyOf(all(queues)), traces);
  }

  @Bean
  EventTopic auditTopic() {
    return Audit.TOPIC;
  }

  @Bean
  Audit audit(
      @Value("${spring.application.name}") String service,
      @Value("${chargeline.audit-key}") String key,
      JdbcClient database,
      TransactionTemplate transaction,
      Outbox outbox,
      Clock clock) {
    return new Audit(service, key, database, transaction, outbox, clock);
  }

  @Bean
  Inbox inbox(JdbcClient database, TransactionTemplate transaction, Clock clock) {
    return new Inbox(database, transaction, clock);
  }

  @Bean
  EventWork eventWork(Inbox inbox, TransactionTemplate transaction, TenantDirectory tenants) {
    return new EventWork(inbox, transaction, tenants);
  }

  @Bean
  KafkaBroker kafkaBroker(KafkaTemplate<String, String> kafka, KafkaAdmin admin, Traces traces) {
    return new KafkaBroker(kafka, admin, traces);
  }

  @Bean
  RabbitBroker rabbitBroker(RabbitTemplate rabbit, AmqpAdmin admin, Traces traces) {
    return new RabbitBroker(rabbit, admin, traces);
  }

  @Bean
  Relays relays(JdbcConnectionDetails database, List<Broker> brokers) {
    Properties login = new Properties();
    login.setProperty("user", database.getUsername());
    login.setProperty("password", database.getPassword());
    login.setProperty("connectTimeout", "2");
    login.setProperty("socketTimeout", "5");
    login.setProperty("ApplicationName", "outbox-relay");
    return new Relays(
        brokers.stream()
            .map(
                broker ->
                    new Relay(
                        () -> DriverManager.getConnection(database.getJdbcUrl(), login), broker))
            .toList());
  }

  @Bean
  KafkaAdmin.NewTopics eventTopics(
      ObjectProvider<EventTopic> topics,
      ObjectProvider<EventConsumer> consumers,
      MessagingSettings settings) {
    return Topology.topics(all(topics), all(consumers), settings.replicas());
  }

  @Bean
  Declarables jobQueues(ObjectProvider<JobQueue> queues) {
    return Topology.queues(all(queues));
  }

  @Bean
  DeadLetterTopics deadLetterTopics(
      KafkaTemplate<String, String> kafka, ConsumerFactory<String, String> consumers, Clock clock) {
    return new DeadLetterTopics(kafka, consumers, clock);
  }

  @Bean
  DeadLetters deadLetters(
      DeadLetterTopics topics,
      RabbitTemplate rabbit,
      RabbitBroker broker,
      EventWork work,
      Audit audit,
      ObjectProvider<EventConsumer> consumers,
      ObjectProvider<JobQueue> queues) {
    return new DeadLetters(
        topics, new DeadLetterQueues(rabbit, broker), work, audit, all(consumers), all(queues));
  }

  @Bean(defaultCandidate = false)
  ThreadPoolTaskScheduler messagingScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setThreadNamePrefix("messaging-");
    scheduler.setDaemon(true);
    scheduler.setPoolSize(3);
    return scheduler;
  }

  @Bean
  EventConsumers eventConsumers(
      @Value("${spring.application.name}") String service,
      ObjectProvider<EventConsumer> consumers,
      EventWork work,
      DeadLetterTopics dead,
      MessagingSettings settings,
      ConsumerFactory<String, String> kafka,
      @Qualifier("messagingScheduler") TaskScheduler scheduler,
      Traces traces) {
    return new EventConsumers(
        service, all(consumers), work, dead, settings, kafka, scheduler, traces);
  }

  @Bean
  Telemetry telemetry(
      @Value("${spring.application.name}") String service,
      MeterRegistry metrics,
      JdbcClient database,
      KafkaAdmin kafka,
      AmqpAdmin rabbit,
      DeadLetterTopics dead,
      EventConsumers consumers,
      ObjectProvider<JobQueue> queues) {
    return new Telemetry(
        service,
        metrics,
        database,
        () -> Admin.create(kafka.getConfigurationProperties()),
        rabbit,
        dead,
        consumers,
        all(queues));
  }

  @Bean
  Housekeeping housekeeping(
      JdbcClient database, TransactionTemplate transaction, TenantDirectory tenants, Clock clock) {
    return new Housekeeping(database, transaction, tenants, clock, Clock.systemUTC());
  }

  @Bean
  MonthPartitions monthPartitions(JdbcClient database, MeterRegistry metrics, Clock clock) {
    return new MonthPartitions(database, metrics, clock);
  }

  @Bean
  ApplicationRunner messagingUpkeep(
      Telemetry telemetry,
      Housekeeping housekeeping,
      MonthPartitions months,
      @Qualifier("messagingScheduler") TaskScheduler scheduler) {
    return started -> {
      scheduler.scheduleWithFixedDelay(telemetry::measure, Duration.ofSeconds(15));
      scheduler.scheduleWithFixedDelay(months::ensure, Duration.ofHours(1));
      scheduler.scheduleWithFixedDelay(months::measure, Duration.ofMinutes(1));
      scheduler.scheduleWithFixedDelay(
          housekeeping::tidy, Instant.now().plus(Duration.ofMinutes(2)), Duration.ofHours(1));
    };
  }

  @Bean
  JobWorkers jobWorkers(
      ObjectProvider<JobWorker> workers, EventWork work, ConnectionFactory rabbit, Traces traces) {
    return new JobWorkers(all(workers), work, rabbit, traces);
  }

  private static <T> List<T> all(ObjectProvider<T> declared) {
    return declared.orderedStream().toList();
  }
}
