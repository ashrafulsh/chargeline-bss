package dev.chargeline.gateway.adapter;

import java.util.regex.Pattern;

final class ReturnPath {

  static final String START = "/console";

  private static final Pattern PAGE =
      Pattern.compile("/(console|care)([/?][\\w\\-.~%/?&=+:,@!$'()*;]{0,1000})?");

  private ReturnPath() {}

  static String of(String asked) {
    return asked != null
            && PAGE.matcher(asked).matches()
            && !asked.contains("..")
            && !asked.contains("//")
        ? asked
        : START;
  }
}
