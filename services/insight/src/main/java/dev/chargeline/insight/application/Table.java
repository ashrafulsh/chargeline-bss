package dev.chargeline.insight.application;

import dev.chargeline.insight.application.Trail.Place;
import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.insight.domain.Search;
import dev.chargeline.platform.core.CanonicalJson;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

@Component
public class Table {

  private static final int MOST = 10_000;
  private static final int PART = 200;
  private static final Pattern FORMULA = Pattern.compile("(^|;)(?=[=+\\-@\t\r\n])");
  private static final String BYTE_ORDER_MARK = "\uFEFF";
  private static final String TITLES =
      line(
          Stream.of(
              "Time",
              "Service",
              "Number",
              "Person",
              "Kind",
              "Role",
              "Action",
              "Changed kind",
              "Changed",
              "Reason",
              "Address",
              "Trace",
              "Before",
              "After",
              "Hash"));

  private final Trail trail;

  Table(Trail trail) {
    this.trail = trail;
  }

  public InputStream of(Search search) {
    return new SequenceInputStream(new Parts(search, trail.export(search, null, PART)));
  }

  private final class Parts implements Enumeration<InputStream> {

    private final Search search;
    private List<Recorded> part;
    private String titles = BYTE_ORDER_MARK + TITLES;
    private int written;

    Parts(Search search, List<Recorded> first) {
      this.search = search;
      this.part = first;
    }

    @Override
    public boolean hasMoreElements() {
      return titles != null || written < MOST && written % PART == 0 && !next().isEmpty();
    }

    @Override
    public InputStream nextElement() {
      String text =
          (titles == null ? "" : titles)
              + part.stream().map(Table::line).collect(Collectors.joining());
      titles = null;
      written += part.size();
      return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    private List<Recorded> next() {
      part = part.isEmpty() ? part : trail.export(search, Place.of(part.getLast()), PART);
      return part;
    }
  }

  private static String line(Recorded entry) {
    return line(
        Stream.of(
            entry.at().toString(),
            entry.service(),
            String.valueOf(entry.seq()),
            entry.actorId(),
            entry.actorKind(),
            text(entry.role()),
            entry.action(),
            entry.subjectType(),
            entry.subjectId(),
            text(entry.reason()),
            text(entry.sourceIp()),
            text(entry.traceId()),
            json(entry.before()),
            json(entry.after()),
            entry.hash()));
  }

  private static String line(Stream<String> cells) {
    return cells.map(Table::cell).collect(Collectors.joining(",", "", "\r\n"));
  }

  private static String cell(String text) {
    return '"' + FORMULA.matcher(text).replaceAll("$0'").replace("\"", "\"\"") + '"';
  }

  private static String text(String value) {
    return value == null ? "" : value;
  }

  private static String json(Map<String, Object> values) {
    return values == null ? "" : CanonicalJson.of(values);
  }
}
