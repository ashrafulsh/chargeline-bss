package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.chargeline.platform.test.EventContract;
import dev.chargeline.platform.test.LocalServices;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.AlterConfigOp.OpType;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.config.ConfigResource.Type;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class CatalogEventIT extends CatalogTest {

  private static final String TOPIC = "commerce.catalog.v1";
  private static final Duration PATIENCE = Duration.ofSeconds(90);

  @Test
  void theEventCarriesTheWholeVersion() {
    Answer version = published("LK-POST-20", terms("20.00"));

    JsonNode data =
        EventContract.dataOf(messages(version.id(), 1).getFirst().value(), "offering.published", 1);

    assertThat(data.get("state").asString()).isEqualTo("PUBLISHED");
    assertThat(data.get("prices"))
        .isEqualTo(
            JSON.readTree(
                """
                [{"kind":"RECURRING","pricePerStep":"20","taxCategory":"DEMO-STD"},
                 {"kind":"USAGE","ratingGroup":10,"unit":"BYTE","pricePerStep":"0.001",
                  "stepUnits":102400,"minimumUnits":0,"taxCategory":"DEMO-STD"},
                 {"kind":"USAGE","ratingGroup":30,"unit":"SECOND","pricePerStep":"0.045",
                  "stepUnits":30,"minimumUnits":60,"taxCategory":"DEMO-STD"}]
                """));
    assertThat(data.get("allowances").get(0))
        .isEqualTo(
            JSON.readTree(
                """
                {"ratingGroups":[10],"unit":"BYTE","amount":5368709120,"validity":"CYCLE",
                 "priority":20,"shareable":true,"stopWhenEmpty":false}
                """));
  }

  @Test
  void theLastRecordOfARetiredVersionStillHoldsItsPricesAfterCompaction() {
    Answer version = published("LK-POST-20", terms("20.00"));
    retire(version);
    List<ConsumerRecord<String, String>> both = messages(version.id(), 2);
    assertThat(both).hasSize(2);

    compactNow();
    try (KafkaProducer<String, String> others = producer()) {
      await()
          .atMost(PATIENCE)
          .pollInterval(Duration.ofSeconds(1))
          .untilAsserted(
              () -> {
                others.send(
                    new ProducerRecord<>(
                        TOPIC, both.getFirst().partition(), "later", "a later event"));
                others.flush();
                assertThat(messages(version.id(), 1)).hasSize(1);
              });
    }

    JsonNode data =
        EventContract.dataOf(messages(version.id(), 1).getFirst().value(), "offering.retired", 1);
    assertThat(data.get("state").asString()).isEqualTo("RETIRED");
    assertThat(data.get("prices")).hasSize(3);
    assertThat(data.get("allowances")).hasSize(2);
  }

  private static void compactNow() {
    ConfigResource topic = new ConfigResource(Type.TOPIC, TOPIC);
    List<AlterConfigOp> settings =
        Map.of(
                "segment.ms", "500",
                "min.cleanable.dirty.ratio", "0.001",
                "max.compaction.lag.ms", "500")
            .entrySet()
            .stream()
            .map(
                entry ->
                    new AlterConfigOp(
                        new ConfigEntry(entry.getKey(), entry.getValue()), OpType.SET))
            .toList();
    try (Admin admin = Admin.create(Map.of("bootstrap.servers", LocalServices.kafkaAddress()))) {
      admin
          .incrementalAlterConfigs(Map.of(topic, settings))
          .all()
          .toCompletionStage()
          .toCompletableFuture()
          .join();
    }
  }

  private static KafkaProducer<String, String> producer() {
    return new KafkaProducer<>(
        Map.of("bootstrap.servers", LocalServices.kafkaAddress()),
        new StringSerializer(),
        new StringSerializer());
  }

  private static List<ConsumerRecord<String, String>> messages(String key, int atLeast) {
    List<ConsumerRecord<String, String>> found = new ArrayList<>();
    await()
        .atMost(PATIENCE)
        .until(
            () -> {
              found.clear();
              found.addAll(fromTheStart(key));
              return found.size() >= atLeast;
            });
    return found;
  }

  private static List<ConsumerRecord<String, String>> fromTheStart(String key) {
    Map<String, Object> settings =
        Map.of(
            "bootstrap.servers",
            LocalServices.kafkaAddress(),
            "key.deserializer",
            StringDeserializer.class,
            "value.deserializer",
            StringDeserializer.class);
    List<ConsumerRecord<String, String>> found = new ArrayList<>();
    try (KafkaConsumer<String, String> reader = new KafkaConsumer<>(settings)) {
      List<TopicPartition> partitions =
          reader.partitionsFor(TOPIC).stream()
              .map(partition -> new TopicPartition(TOPIC, partition.partition()))
              .toList();
      reader.assign(partitions);
      reader.seekToBeginning(partitions);
      Map<TopicPartition, Long> ends = reader.endOffsets(partitions);
      while (partitions.stream().anyMatch(part -> reader.position(part) < ends.get(part))) {
        for (ConsumerRecord<String, String> message : reader.poll(Duration.ofMillis(200))) {
          if (key.equals(message.key())) {
            found.add(message);
          }
        }
      }
    }
    return found;
  }
}
