package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.yaml.snakeyaml.Yaml;

class ComposeBindingTest {

  private static final Path REPOSITORY = Path.of("../..");
  private static final Path COMPOSE_FILE = REPOSITORY.resolve("deploy/compose/compose.yaml");
  private static final String LOCAL_PORT_IN_RANGE = "127\\.0\\.0\\.1:210[0-9]{2}:[0-9]+";

  @Test
  void projectIsNamedAfterTheRepository() throws IOException {
    assertThat(compose()).containsEntry("name", "chargeline-bss");
  }

  @TestFactory
  Stream<DynamicTest> everyContainerIsConfined() throws IOException {
    return services().entrySet().stream()
        .map(
            service ->
                DynamicTest.dynamicTest(
                    service.getKey(), () -> assertConfined(service.getValue())));
  }

  @TestFactory
  Stream<DynamicTest> publishedPortIsTheOneTheServiceListensOn() throws IOException {
    return services().entrySet().stream()
        .filter(
            service -> String.valueOf(service.getValue().get("image")).startsWith("chargeline/"))
        .map(
            service ->
                DynamicTest.dynamicTest(
                    service.getKey(),
                    () ->
                        assertThat(list(service.getValue(), "ports"))
                            .contains(localPort(listeningPort(service.getKey())))));
  }

  private static String localPort(Object port) {
    return "127.0.0.1:" + port + ":" + port;
  }

  private static Object listeningPort(String service) throws IOException {
    Path module = REPOSITORY.resolve(service.equals("sandbox") ? service : "services/" + service);
    Path settings = module.resolve("src/main/resources/application.yaml");
    return StreamSupport.stream(new Yaml().loadAll(Files.readString(settings)).spliterator(), false)
        .map(part -> ((Map<?, ?>) part).get("server"))
        .filter(Objects::nonNull)
        .map(server -> ((Map<?, ?>) server).get("port"))
        .findFirst()
        .orElseThrow();
  }

  private static void assertConfined(Map<String, Object> service) {
    assertThat(list(service, "ports"))
        .allSatisfy(port -> assertThat(port).matches(LOCAL_PORT_IN_RANGE));
    assertThat(service.get("mem_limit")).as("mem_limit").isNotNull();
    assertThat(service).containsEntry("read_only", true);
    assertThat(list(service, "cap_drop")).containsExactly("ALL");
    assertThat(list(service, "security_opt")).contains("no-new-privileges:true");
    assertThat(String.valueOf(service.get("user"))).matches("[1-9][0-9]*:[0-9]+");
    assertThat(service).containsKey("healthcheck").doesNotContainKey("privileged");
    assertThat(String.valueOf(service.get("image"))).matches("\\$\\{[A-Z_]+_IMAGE}|chargeline/.+");
  }

  private static List<String> list(Map<String, Object> service, String key) {
    return service.get(key) instanceof List<?> values
        ? values.stream().map(String::valueOf).toList()
        : List.of();
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Map<String, Object>> services() throws IOException {
    return (Map<String, Map<String, Object>>) compose().get("services");
  }

  private static Map<String, Object> compose() throws IOException {
    return new Yaml().load(Files.readString(COMPOSE_FILE));
  }
}
