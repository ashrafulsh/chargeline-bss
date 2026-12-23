package dev.chargeline.platform.test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ChildJvm {

  private ChildJvm() {}

  public static Process start(
      Class<?> main, Path log, Map<String, String> environment, List<String> arguments)
      throws IOException {
    List<String> command =
        command(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(), main, arguments);
    Files.createDirectories(log.getParent());
    ProcessBuilder child =
        new ProcessBuilder(command)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
    child.environment().putAll(environment);
    return child.start();
  }

  static List<String> command(String java, Class<?> main, List<String> arguments) {
    String classPath =
        System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
    List<String> command =
        new ArrayList<>(List.of(java, "-Xmx384m", "-cp", classPath, main.getName()));
    command.addAll(arguments);
    return command;
  }
}
