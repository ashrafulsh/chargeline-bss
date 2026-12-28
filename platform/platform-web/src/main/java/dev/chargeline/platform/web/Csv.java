package dev.chargeline.platform.web;

import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class Csv {

  public static final String BYTE_ORDER_MARK = "\uFEFF";

  private static final Pattern FORMULA = Pattern.compile("(^|;)(?=[=+\\-@\t\r\n])");

  private Csv() {}

  public static String line(Stream<String> cells) {
    return cells.map(Csv::cell).collect(Collectors.joining(",", "", "\r\n"));
  }

  private static String cell(String text) {
    return '"' + FORMULA.matcher(text).replaceAll("$0'").replace("\"", "\"\"") + '"';
  }
}
