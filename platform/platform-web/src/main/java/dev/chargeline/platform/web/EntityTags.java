package dev.chargeline.platform.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

public final class EntityTags {

  private static final int LONGEST_NUMBER = 18;
  private static final long NEVER = -1;

  private EntityTags() {}

  public static String of(long version) {
    return "\"" + version + "\"";
  }

  public static long version(String ifMatch) {
    String number = opaque(ifMatch);
    if (number.isEmpty()
        || number.length() > LONGEST_NUMBER
        || !number.chars().allMatch(letter -> letter >= '0' && letter <= '9')) {
      return NEVER;
    }
    return Long.parseLong(number);
  }

  public static void require(String ifMatch, String current) {
    if (!('"' + opaque(ifMatch) + '"').equals(current)) {
      throw stale();
    }
  }

  public static ErrorResponseException stale() {
    return Problems.refusal(
        HttpStatus.PRECONDITION_FAILED,
        "changed-meanwhile",
        "Somebody changed this in the meantime. Read it again, then repeat your change.");
  }

  private static String opaque(String ifMatch) {
    if (ifMatch == null || ifMatch.isBlank()) {
      throw Problems.refusal(
          HttpStatus.PRECONDITION_REQUIRED,
          "if-match-missing",
          "Send the ETag of what you read in the header If-Match.");
    }
    if (ifMatch.length() < 2 || !ifMatch.startsWith("\"") || !ifMatch.endsWith("\"")) {
      return "";
    }
    return ifMatch.substring(1, ifMatch.length() - 1);
  }
}
