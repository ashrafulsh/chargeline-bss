package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.MessageChannel;
import dev.chargeline.commerce.domain.MessageText;
import dev.chargeline.commerce.domain.TemplateRefused;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.stream.Stream;

public final class MessageTypes {

  static final String CUSTOMER = "customer";
  static final String OPERATOR = "operator";

  public record Type(
      String type, boolean urgent, boolean noDailyLimit, SequencedMap<String, String> samples) {}

  record Text(String type, MessageChannel channel, String subject, String body) {}

  private record Entry(
      String type,
      boolean urgent,
      boolean noDailyLimit,
      LinkedHashMap<String, String> samples,
      String subject,
      String email,
      String sms) {}

  private static final String FILE = "/notification-templates.json";
  private static final List<Entry> ENTRIES = entries();
  private static final SequencedMap<String, Type> TYPES = types();
  private static final List<Text> TEXTS = texts();

  private MessageTypes() {}

  static Collection<Type> all() {
    return TYPES.sequencedValues();
  }

  static Optional<Type> named(String type) {
    return Optional.ofNullable(TYPES.get(type));
  }

  static Type known(String type) {
    return named(type).orElseThrow(() -> new TemplateRefused(TemplateRefused.Reason.TYPE_UNKNOWN));
  }

  static List<Text> firstTexts() {
    return TEXTS;
  }

  private static List<Entry> entries() {
    try (InputStream file = MessageTypes.class.getResourceAsStream(FILE)) {
      return List.of(OfferTable.JSON.readValue(file, Entry[].class));
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }

  private static SequencedMap<String, Type> types() {
    SequencedMap<String, Type> types = new LinkedHashMap<>();
    for (Entry entry : ENTRIES) {
      SequencedMap<String, String> samples = new LinkedHashMap<>();
      samples.put(CUSTOMER, "Mira Thorne");
      samples.put(OPERATOR, "Larkfield");
      samples.putAll(entry.samples());
      types.put(
          entry.type(), new Type(entry.type(), entry.urgent(), entry.noDailyLimit(), samples));
    }
    return types;
  }

  private static List<Text> texts() {
    List<Text> texts =
        ENTRIES.stream()
            .flatMap(
                entry ->
                    Stream.of(
                            new Text(
                                entry.type(), MessageChannel.EMAIL, entry.subject(), entry.email()),
                            new Text(entry.type(), MessageChannel.SMS, null, entry.sms()))
                        .filter(text -> text.body() != null))
            .toList();
    texts.forEach(
        text ->
            MessageText.check(
                text.channel(),
                text.subject(),
                text.body(),
                TYPES.get(text.type()).samples().keySet()));
    return texts;
  }
}
