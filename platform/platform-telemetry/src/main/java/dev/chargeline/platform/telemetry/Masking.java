package dev.chargeline.platform.telemetry;

import java.util.regex.Pattern;

final class Masking {

  private static final String LOCAL = "[A-Za-z0-9._+'-]";
  private static final String ALONE = "(?<![A-Za-z0-9-])";
  private static final String ENDS = "(?![A-Za-z0-9-])";

  private static final Pattern PERSONAL =
      Pattern.compile(
          String.join(
              "|",
              ALONE + "nai-[^\\s\"'&;,)\\]}]++",
              ALONE + "(?:imsi|msisdn)-\\d{5,15}+",
              "(?<!"
                  + LOCAL
                  + ")"
                  + LOCAL
                  + "++(?:@|%40)(?:[A-Za-z0-9-]++\\.(?=[A-Za-z0-9-]))++[A-Za-z]{2,}+",
              "(?:\\+|%2B)\\d(?:(?:[ ().-]|%20){0,3}+\\d){6,14}+",
              ALONE + "\\d{4}[ -]\\d{4}[ -]\\d{4}[ -]\\d{1,7}+" + ENDS,
              ALONE + "\\d{4}[ -]\\d{6}[ -]\\d{5}" + ENDS,
              ALONE + "\\d{10,19}+" + ENDS),
          Pattern.CASE_INSENSITIVE);

  private Masking() {}

  static String mask(String text) {
    return PERSONAL.matcher(text).replaceAll("***");
  }
}
