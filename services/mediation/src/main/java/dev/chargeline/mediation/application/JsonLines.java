package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.FileLine;
import dev.chargeline.mediation.domain.FileRefused;
import dev.chargeline.mediation.domain.FileRefused.Reason;
import java.util.Map;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class JsonLines {

  private static final JsonMapper MAPPER =
      JsonMapper.builder()
          .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .build();
  private static final Map<String, Shape> SHAPES =
      Map.of(
          "H", new Shape(FileLine.Header.class, Set.of("format", "source", "sequence", "madeAt")),
          "R",
              new Shape(
                  FileLine.Usage.class,
                  Set.of(
                      "recordId",
                      "identifierKind",
                      "identifier",
                      "ratingGroup",
                      "start",
                      "seconds",
                      "uplink",
                      "downlink",
                      "otherUnits",
                      "network",
                      "chargingId",
                      "part",
                      "last")),
          "T", new Shape(FileLine.Trailer.class, Set.of("records", "units")));

  private record Shape(Class<? extends FileLine> type, Set<String> names) {}

  private JsonLines() {}

  static FileLine parsed(String text, long line) {
    try {
      JsonNode node = MAPPER.readTree(text);
      Shape shape = SHAPES.get(node.path("line").asString(""));
      if (shape == null
          || !node.propertyStream()
              .allMatch(
                  field ->
                      field.getKey().equals("line")
                          || shape.names().contains(field.getKey())
                              && (field.getValue().isString()
                                  || field.getValue().isIntegralNumber())
                              && FileLine.isPlain(field.getValue().asString()))) {
        throw new FileRefused(Reason.FILE_LINE_INVALID, line);
      }
      var whole = MAPPER.createObjectNode();
      shape.names().forEach(name -> whole.put(name, node.path(name).asString("")));
      return MAPPER.treeToValue(whole, shape.type());
    } catch (JacksonException broken) {
      throw new FileRefused(Reason.FILE_LINE_INVALID, line);
    }
  }
}
