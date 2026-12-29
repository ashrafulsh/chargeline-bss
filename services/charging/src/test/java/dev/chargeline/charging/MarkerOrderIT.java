package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.charging.application.Charges;
import dev.chargeline.charging.application.Markers;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Message;
import dev.chargeline.platform.messaging.Outbox;
import dev.chargeline.platform.test.LocalServices;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class MarkerOrderIT extends ChargingTest {

  private static final int WRITERS = 16;
  private static final int ROUNDS = 200;
  private static final int PARTITIONS = 12;
  private static final LocalDate FIRST = LocalDate.parse("2026-07-01");
  private static final List<TopicPartition> ALL =
      IntStream.range(0, PARTITIONS)
          .mapToObj(number -> new TopicPartition(Charges.TOPIC.name(), number))
          .toList();

  private record Told(int partition, String type, JsonNode data) {

    private boolean isMarker() {
      return type.equals("cutoff.reached");
    }

    private long txid() {
      return data.get("txid").asLong();
    }

    private String period() {
      return data.get("periodEnd").asString();
    }
  }

  @Autowired private Markers markers;
  @Autowired private Outbox outbox;

  @Test
  void noChargeOfAnOlderTransactionFollowsItsMarker() throws Exception {
    AtomicBoolean writing = new AtomicBoolean(true);
    try (KafkaConsumer<String, String> reader = reader();
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<?>> writers = new ArrayList<>();
      for (int number = 0; number < WRITERS; number++) {
        writers.add(
            threads.submit(
                () -> {
                  while (writing.get()) {
                    write();
                  }
                }));
      }
      try {
        for (int round = 0; round < ROUNDS; round++) {
          pause(100);
          itIs(
              FIRST
                  .plusDays(round)
                  .atTime(LocalTime.of(6, 1))
                  .atZone(ZoneId.of("Europe/Berlin"))
                  .toInstant()
                  .toString());
          TenantContext.call(
              operator,
              () -> {
                markers.workForOne();
                return null;
              });
        }
      } finally {
        writing.set(false);
      }
      for (Future<?> writer : writers) {
        writer.get();
      }
      await().atMost(Duration.ofMinutes(1)).until(() -> waiting() == 0);

      check(everything(reader));
    }
  }

  private void check(List<Told> events) {
    List<Told> charges = events.stream().filter(event -> !event.isMarker()).toList();
    List<Told> sent = events.stream().filter(Told::isMarker).toList();
    assertThat(sent.stream().map(Told::period).distinct()).hasSize(ROUNDS);
    assertThat(charges).hasSizeGreaterThan(ROUNDS);

    long[] highest = new long[PARTITIONS];
    List<Told> tooLate = new ArrayList<>();
    for (Told event : events) {
      if (event.isMarker()) {
        highest[event.partition()] = Math.max(highest[event.partition()], event.txid());
      } else if (event.txid() < highest[event.partition()]) {
        tooLate.add(event);
      }
    }
    assertThat(tooLate).isEmpty();

    assertThat(sent)
        .allSatisfy(
            marker -> {
              List<Told> counted =
                  charges.stream()
                      .filter(charge -> charge.txid() < marker.txid())
                      .filter(charge -> charge.period().equals(marker.period()))
                      .toList();
              assertThat(marker.data().get("chargeCount").asInt()).isEqualTo(counted.size());
              assertThat(new BigDecimal(marker.data().get("netSum").asString()))
                  .isEqualByComparingTo(
                      counted.stream()
                          .map(charge -> new BigDecimal(charge.data().get("net").asString()))
                          .reduce(BigDecimal.ZERO, BigDecimal::add));
            });
  }

  private void write() {
    ThreadLocalRandom random = ThreadLocalRandom.current();
    boolean isTakenBack = random.nextInt(20) == 0;
    TenantContext.call(
        operator,
        () ->
            transaction.execute(
                status -> {
                  one(random);
                  pause(150);
                  one(random);
                  pause(150);
                  if (isTakenBack) {
                    status.setRollbackOnly();
                  }
                  return null;
                }));
  }

  private void one(ThreadLocalRandom random) {
    UUID charge = UUID.randomUUID();
    String account = UUID.randomUUID().toString();
    String periodEnd = FIRST.plusDays(random.nextInt(ROUNDS)).toString();
    BigDecimal net = BigDecimal.valueOf(random.nextLong(1, 1_000_000), 6);
    long txid =
        database
            .sql(
                """
                insert into charge (id, tenant_id, source, source_ref, account_id, subscription_id,
                  event_start, event_end, net, tax, gross, currency, offering_version_id,
                  tax_category, period_start, period_end, explanation)
                values (:id, current_setting('app.tenant_id')::uuid, 'PURCHASE', :ref,
                  cast(:account as uuid), :id, '2027-01-10T10:00Z', '2027-01-10T10:00Z', :net, 0,
                  :net, 'EUR', :id, 'DEMO-STD', '2026-06-01', cast(:end as date), '{}')
                returning txid::text::bigint
                """)
            .param("id", charge)
            .param("ref", charge.toString())
            .param("account", account)
            .param("net", net)
            .param("end", periodEnd)
            .query(Long.class)
            .single();
    outbox.publish(
        Charges.TOPIC,
        List.of(
            new Message(
                account,
                "charge.recorded",
                1,
                Map.of("txid", txid, "periodEnd", periodEnd, "net", net.toPlainString()))));
  }

  private long waiting() {
    return owner()
        .queryForObject(
            "select count(*) from outbox_event where tenant_id = ? and published_at is null",
            Long.class,
            operator);
  }

  private static KafkaConsumer<String, String> reader() {
    KafkaConsumer<String, String> reader =
        new KafkaConsumer<>(
            Map.of("bootstrap.servers", LocalServices.kafkaAddress()),
            new StringDeserializer(),
            new StringDeserializer());
    reader.assign(ALL);
    reader.seekToEnd(ALL);
    ALL.forEach(reader::position);
    return reader;
  }

  private List<Told> everything(KafkaConsumer<String, String> reader) {
    Map<TopicPartition, Long> ends = reader.endOffsets(ALL);
    List<Told> events = new ArrayList<>();
    long deadline = System.nanoTime() + Duration.ofMinutes(1).toNanos();
    while (ALL.stream().anyMatch(one -> reader.position(one) < ends.get(one))) {
      assertThat(System.nanoTime()).as("%s events read", events.size()).isLessThan(deadline);
      reader
          .poll(Duration.ofSeconds(1))
          .forEach(
              stored -> {
                JsonNode event = JSON.readTree(stored.value());
                if (event.get("tenantId").asString().equals(operator.toString())) {
                  events.add(
                      new Told(
                          stored.partition(), event.get("type").asString(), event.get("data")));
                }
              });
    }
    return events;
  }

  private static void pause(int longestMillis) {
    try {
      Thread.sleep(ThreadLocalRandom.current().nextInt(longestMillis + 1));
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }
}
