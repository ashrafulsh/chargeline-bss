package dev.chargeline.commerce.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MessageText {

  private static final int LONGEST_SUBJECT = 150;
  private static final Pattern PLACEHOLDER =
      Pattern.compile("\\{\\{ ?([A-Za-z][A-Za-z0-9_-]{0,39}) ?}}");
  private static final String UNSEEN_CHARACTERS =
      "\\p{Cc}\\p{Cs}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069";
  private static final Pattern UNSEEN = Pattern.compile("[" + UNSEEN_CHARACTERS + "]");
  private static final Pattern UNSEEN_RUN = Pattern.compile("[" + UNSEEN_CHARACTERS + "]+");
  private static final Pattern UNSEEN_IN_LINES =
      Pattern.compile("[" + UNSEEN_CHARACTERS + "&&[^\\n]]");

  private MessageText() {}

  public static String rendered(String text, Map<String, String> values) {
    return PLACEHOLDER
        .matcher(text)
        .replaceAll(
            found -> {
              String value = values.get(found.group(1));
              if (value == null) {
                throw new ValueMissing(found.group(1));
              }
              return Matcher.quoteReplacement(UNSEEN_RUN.matcher(value).replaceAll(" "));
            });
  }

  public static void check(
      MessageChannel channel, String subject, String body, Set<String> placeholders) {
    List<Fault> faults = new ArrayList<>();
    if (channel == MessageChannel.SMS) {
      refuse(
          faults,
          subject != null,
          "subject.not-possible",
          "/subject",
          channel.shown() + " has no subject.");
    } else if (subject == null || subject.isBlank()) {
      refuse(faults, true, "subject.missing", "/subject", "Give the email a subject.");
    } else {
      refuse(
          faults,
          length(subject) > LONGEST_SUBJECT,
          "subject.too-long",
          "/subject",
          "A subject has up to " + LONGEST_SUBJECT + " characters.");
      refuse(
          faults,
          UNSEEN.matcher(subject).find(),
          "subject.invalid",
          "/subject",
          "The subject is one line that can be seen.");
      unknown(faults, "/subject", subject, placeholders);
    }
    refuse(faults, body.isBlank(), "body.missing", "/body", "Write the text of the message.");
    refuse(
        faults,
        length(body) > channel.longestBody(),
        "body.too-long",
        "/body",
        channel.shown() + " text has up to " + channel.longestBody() + " characters.");
    refuse(
        faults,
        UNSEEN_IN_LINES.matcher(body).find(),
        "body.invalid",
        "/body",
        "The text has a character that cannot be seen.");
    unknown(faults, "/body", body, placeholders);
    if (!faults.isEmpty()) {
      throw new TemplateRefused(TemplateRefused.Reason.INVALID, faults);
    }
  }

  private static void unknown(
      List<Fault> faults, String pointer, String text, Set<String> placeholders) {
    PLACEHOLDER
        .matcher(text)
        .results()
        .map(found -> found.group(1))
        .distinct()
        .filter(name -> !placeholders.contains(name))
        .limit(10)
        .forEach(
            name ->
                faults.add(
                    new Fault(
                        "placeholder.unknown",
                        pointer,
                        "There is no value {{" + name + "}} for this message.")));
  }

  private static void refuse(
      List<Fault> faults, boolean isWrong, String code, String pointer, String detail) {
    if (isWrong) {
      faults.add(new Fault(code, pointer, detail));
    }
  }

  private static int length(String text) {
    return text.codePointCount(0, text.length());
  }
}
