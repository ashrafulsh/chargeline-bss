package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class GrafanaFilesTest {

  private static final Path REPOSITORY = Path.of("../..");
  private static final Path GRAFANA = REPOSITORY.resolve("deploy/compose/grafana");

  @TestFactory
  Stream<DynamicTest> everyAlertLeadsToARunbookThatExists() throws IOException {
    return rules().stream()
        .map(
            rule ->
                DynamicTest.dynamicTest(
                    String.valueOf(rule.get("title")),
                    () -> {
                      assertThat(rule.get("labels")).isInstanceOf(Map.class);
                      Object runbook = ((Map<?, ?>) rule.get("labels")).get("runbook");
                      assertThat(REPOSITORY.resolve(String.valueOf(runbook))).isRegularFile();
                    }));
  }

  @Test
  void alertsHaveNamesOfTheirOwn() throws IOException {
    assertThat(rules()).hasSizeGreaterThanOrEqualTo(9);
    assertThat(rules().stream().map(rule -> rule.get("uid"))).doesNotHaveDuplicates();
  }

  @TestFactory
  Stream<DynamicTest> everyPanelAsksSomething() throws IOException {
    List<Path> files;
    try (Stream<Path> found = Files.list(GRAFANA.resolve("dashboards"))) {
      files = found.sorted().toList();
    }
    assertThat(files).hasSize(3);
    return files.stream()
        .map(
            file ->
                DynamicTest.dynamicTest(
                    file.getFileName().toString(),
                    () -> {
                      JsonNode board = JsonMapper.shared().readTree(Files.readString(file));
                      assertThat(board.path("uid").asString()).startsWith("chargeline-");
                      assertThat(board.path("panels")).isNotEmpty();
                      assertThat(board.path("panels"))
                          .allSatisfy(
                              panel ->
                                  assertThat(panel.path("targets").path(0).path("expr").asString())
                                      .isNotBlank());
                    }));
  }

  private static List<Map<String, Object>> rules() throws IOException {
    Map<String, List<Map<String, List<Map<String, Object>>>>> alerts =
        new Yaml().load(Files.readString(GRAFANA.resolve("alerts.yaml")));
    return alerts.get("groups").getFirst().get("rules");
  }
}
