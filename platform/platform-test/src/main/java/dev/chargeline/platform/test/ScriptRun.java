package dev.chargeline.platform.test;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

public record ScriptRun(int exit, String output) {

  public static ScriptRun of(Map<String, String> environment, String... command) {
    try {
      ProcessBuilder script = new ProcessBuilder(command).redirectErrorStream(true);
      script.environment().putAll(environment);
      Process process = script.start();
      String output = new String(process.getInputStream().readAllBytes(), UTF_8);
      return new ScriptRun(process.waitFor(), output);
    } catch (IOException missing) {
      throw new UncheckedIOException(missing);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }
}
