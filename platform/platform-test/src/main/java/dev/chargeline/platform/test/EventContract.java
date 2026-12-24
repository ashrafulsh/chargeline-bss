package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class EventContract {

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final SchemaRegistry SCHEMAS =
      SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

  private EventContract() {}

  public static JsonNode dataOf(String message, String type, int version) {
    follows(message, text("envelope.schema.json"));
    JsonNode envelope = JSON.readTree(message);
    assertThat(envelope.get("type").asString()).isEqualTo(type);
    assertThat(envelope.get("schemaVersion").asInt()).isEqualTo(version);
    JsonNode data = envelope.get("data");
    check(type, version, data);
    return data;
  }

  public static void check(String type, int version, JsonNode data) {
    String schema = text(type + ".v" + version + ".schema.json");
    follows(data.toString(), schema);
    assertThat(data.propertyNames())
        .as("fields that the schema does not know")
        .isSubsetOf(JSON.readTree(schema).get("properties").propertyNames());
  }

  private static void follows(String json, String schema) {
    assertThat(
            SCHEMAS
                .getSchema(schema)
                .validate(
                    json,
                    InputFormat.JSON,
                    context ->
                        context.executionConfig(config -> config.formatAssertionsEnabled(true))))
        .as(json)
        .isEqualTo(List.of());
  }

  private static String text(String file) {
    try {
      return Files.readString(PinnedImages.REPOSITORY.resolve("contracts/events").resolve(file));
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }
}
