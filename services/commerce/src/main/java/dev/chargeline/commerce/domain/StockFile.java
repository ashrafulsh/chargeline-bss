package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.LineRefused.Reason;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public final class StockFile {

  public record Card(String iccid, String supi) {}

  private static final int MOST_LINES = 10_000;
  private static final int MOST_FAULTS = 100;
  private static final Pattern NUMBER = Pattern.compile("\\+[1-9][0-9]{6,14}");
  private static final Pattern ICCID = Pattern.compile("[0-9]{18,20}");
  private static final Pattern SUPI = Pattern.compile("imsi-[0-9]{15}");

  private final List<Fault> faults = new ArrayList<>();

  private StockFile() {}

  public static List<String> numbers(String csv) {
    StockFile file = new StockFile();
    List<String> numbers = file.lines(csv, "number");
    Set<String> seen = new HashSet<>();
    for (int place = 0; place < numbers.size(); place++) {
      String number = numbers.get(place);
      if (file.isLike(NUMBER, number, "number", place, "Write a number like +9995550100.")) {
        file.isNew(seen, number, "number", place);
      }
    }
    file.finish();
    return numbers;
  }

  public static List<Card> cards(String csv) {
    StockFile file = new StockFile();
    List<Card> cards =
        file.lines(csv, "iccid,supi").stream()
            .map(line -> line.split(",", 2))
            .map(cells -> new Card(cells[0], cells.length == 1 ? "" : cells[1]))
            .toList();
    Set<String> seen = new HashSet<>();
    for (int place = 0; place < cards.size(); place++) {
      Card card = cards.get(place);
      if (file.isLike(ICCID, card.iccid(), "iccid", place, "A card number has 18 to 20 digits.")
          && file.isLike(SUPI, card.supi(), "supi", place, "Write imsi- and 15 digits.")
          && file.isNew(seen, card.iccid(), "iccid", place)) {
        file.isNew(seen, card.supi(), "supi", place);
      }
    }
    file.finish();
    return cards;
  }

  private List<String> lines(String csv, String header) {
    List<String> lines = csv.lines().map(String::strip).toList();
    if (lines.isEmpty() || !lines.getFirst().replace("\uFEFF", "").equals(header)) {
      throw refused(new Fault("header.wrong", "/1", "The first line reads " + header + "."));
    }
    int end = lines.size();
    while (lines.get(end - 1).isEmpty()) {
      end--;
    }
    if (end == 1) {
      throw refused(new Fault("lines.none", "/2", "There is no line below the first one."));
    }
    if (end > MOST_LINES + 1) {
      throw refused(
          new Fault(
              "lines.too-many",
              "/" + (MOST_LINES + 2),
              "One file has at most 10,000 lines below the first one. Split it."));
    }
    return lines.subList(1, end);
  }

  private boolean isLike(Pattern form, String value, String name, int place, String detail) {
    boolean right = form.matcher(value).matches();
    if (!right) {
      add(new Fault(name + ".invalid", pointer(place), detail));
    }
    return right;
  }

  private boolean isNew(Set<String> seen, String value, String name, int place) {
    boolean first = seen.add(value);
    if (!first) {
      add(new Fault(name + ".twice", pointer(place), "This stands in the file twice."));
    }
    return first;
  }

  private void add(Fault fault) {
    if (faults.size() < MOST_FAULTS) {
      faults.add(fault);
    }
  }

  private void finish() {
    if (!faults.isEmpty()) {
      throw LineRefused.because(Reason.IMPORT_INVALID, faults);
    }
  }

  private static String pointer(int place) {
    return "/" + (place + 2);
  }

  private static LineRefused refused(Fault fault) {
    return LineRefused.because(Reason.IMPORT_INVALID, List.of(fault));
  }
}
