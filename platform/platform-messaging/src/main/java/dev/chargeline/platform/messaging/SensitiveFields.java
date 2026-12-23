package dev.chargeline.platform.messaging;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

final class SensitiveFields {

  private static final Pattern TYPE = Pattern.compile("[a-z0-9-]+(\\.[a-z0-9-]+)*");
  private static final Set<String> SCALARS = Set.of("string", "number", "integer", "boolean");
  private static final StringNode MASK = StringNode.valueOf("***");

  private final Map<String, JsonNode> schemas = new ConcurrentHashMap<>();

  JsonNode masked(Envelope message) {
    return schemaOf(message).map(schema -> masked(message.data(), schema)).orElse(MASK);
  }

  private static JsonNode masked(JsonNode value, JsonNode schema) {
    if (schema == null || schema.path("x-sensitive").asBoolean(false)) {
      return MASK;
    }
    if (value instanceof ObjectNode object) {
      ObjectNode shown = Envelope.JSON.createObjectNode();
      object.forEachEntry(
          (name, field) -> shown.set(name, masked(field, schema.path("properties").get(name))));
      return shown;
    }
    if (value instanceof ArrayNode array) {
      ArrayNode shown = Envelope.JSON.createArrayNode();
      array.forEach(item -> shown.add(masked(item, schema.get("items"))));
      return shown;
    }
    return SCALARS.contains(schema.path("type").asString("")) || schema.has("enum") ? value : MASK;
  }

  private Optional<JsonNode> schemaOf(Envelope message) {
    if (!TYPE.matcher(message.type()).matches()) {
      return Optional.empty();
    }
    String file = "/events/" + message.type() + ".v" + message.schemaVersion() + ".schema.json";
    return Optional.ofNullable(
        schemas.computeIfAbsent(
            file,
            name -> {
              try (InputStream schema = SensitiveFields.class.getResourceAsStream(name)) {
                return schema == null ? null : Envelope.JSON.readTree(schema);
              } catch (IOException unreadable) {
                throw new UncheckedIOException(unreadable);
              }
            }));
  }
}
