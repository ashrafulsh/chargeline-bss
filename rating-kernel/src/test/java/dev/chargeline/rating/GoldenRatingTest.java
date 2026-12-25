package dev.chargeline.rating;

import static dev.chargeline.rating.Scenes.ALLOWANCE;
import static dev.chargeline.rating.Scenes.CAP;
import static dev.chargeline.rating.Scenes.CREDIT;
import static dev.chargeline.rating.Scenes.NOW;
import static dev.chargeline.rating.Scenes.PRICE;
import static dev.chargeline.rating.Scenes.WALLET;
import static dev.chargeline.rating.Scenes.money;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class GoldenRatingTest {

  private static final Path VECTORS = Path.of("src/test/resources/rating-vectors.csv");
  private static final Path REPORT = Path.of("target/vectors.txt");
  private static final Map<UUID, String> NAMES =
      Map.of(ALLOWANCE, "allowance", WALLET, "wallet", CAP, "cap", CREDIT, "credit");
  private static final List<String> LINES = new ArrayList<>();

  record Vector(Map<String, String> cells) {

    String text(String column) {
      return cells.get(column);
    }

    boolean has(String column) {
      return !text(column).isEmpty();
    }

    long number(String column) {
      return Long.parseLong(text(column));
    }

    @Override
    public String toString() {
      return text("id");
    }

    Situation after(long counter) {
      RatingGroup group = RatingGroup.ofCode((int) number("group"));
      PriceRule price =
          PriceRule.of(
              PRICE,
              number("minimum"),
              number("step"),
              money(text("net")),
              has("taxRate") ? money(text("taxRate")) : BigDecimal.ZERO);
      List<BucketView> buckets = new ArrayList<>();
      if (has("allowance")) {
        buckets.add(
            new Allowance(
                ALLOWANCE,
                group.unit(),
                Set.of(group),
                NOW,
                Instant.MAX,
                1,
                number("allowance"),
                has("sharedWith")));
      }
      limit("cap", CAP, Limit.Kind.CAP, group).ifPresent(buckets::add);
      limit("credit", CREDIT, Limit.Kind.CREDIT, group).ifPresent(buckets::add);
      return new Situation(
          group,
          NOW,
          Optional.of(new Tariff(price, new Counter(new CounterKey(PRICE), counter))),
          has("wallet") ? new Wallet(WALLET, money(text("wallet"))) : Money.BILL,
          buckets);
    }

    private Optional<BucketView> limit(String column, UUID id, Limit.Kind kind, RatingGroup group) {
      if (!has(column)) {
        return Optional.empty();
      }
      String[] parts = text(column).split("/");
      return Optional.of(
          new Limit(
              id,
              kind,
              Set.of(group),
              NOW,
              Instant.MAX,
              money(parts[0]),
              money(parts[1]),
              BigDecimal.ZERO,
              parts.length > 2));
    }
  }

  @ParameterizedTest
  @MethodSource("ratings")
  void rates(Vector vector) {
    long counter = vector.number("counter");
    List<Rated> reports = new ArrayList<>();
    for (String units : vector.text("usage").split(" ")) {
      Rated report = Scenes.rated(vector.after(counter), Long.parseLong(units));
      counter = report.counter().units();
      reports.add(report);
    }
    Rated last = reports.getLast();
    PriceRule price = vector.after(0).tariff().orElseThrow().price();
    LINES.add("%s %s -> %s".formatted(vector, vector.text("usage"), reports));

    assertThat(price.stepsFor(counter) * price.step()).isEqualTo(vector.number("billed"));
    assertThat(reports.stream().map(report -> report.net().toString()))
        .containsExactly(vector.text("netAmount").split(" "));
    assertThat(
            last.unfunded()
                .map(rest -> rest.units() + " " + rest.reason() + "," + rest.listValue())
                .orElse(","))
        .isEqualTo(vector.text("unfunded") + "," + vector.text("listValue"));
    assertThat(usedAfter(last, CAP)).isEqualTo(vector.text("capUsed"));
    assertThat(usedAfter(last, CREDIT)).isEqualTo(vector.text("creditUsed"));
  }

  @ParameterizedTest
  @MethodSource("quotas")
  void sizesTheQuota(Vector vector) {
    int others = vector.has("sharedWith") ? (int) vector.number("sharedWith") : 0;
    QuotaDecision decision =
        QuotaPolicy.decide(
            new QuotaInput(vector.after(vector.number("counter")), OptionalLong.empty(), others));
    LINES.add("%s -> %s".formatted(vector, decision));

    String told =
        switch (decision) {
          case Grant grant ->
              "%d,%s,%s"
                  .formatted(
                      grant.units(),
                      grant.holds().stream()
                          .map(hold -> NAMES.get(hold.bucket()) + "=" + amountOf(hold))
                          .collect(Collectors.joining(" ")),
                      grant.isLast());
          case Refusal refusal -> "0," + refusal.shortage() + ",";
          case NoPrice none -> none.toString();
        };
    assertThat(told)
        .isEqualTo(
            Stream.of("grant", "holds", "last").map(vector::text).collect(Collectors.joining(",")));
  }

  @AfterAll
  static void writeTheReport() throws IOException {
    Files.createDirectories(REPORT.getParent());
    Files.write(REPORT, LINES);
  }

  static Stream<Vector> ratings() throws IOException {
    return vectors("RATE");
  }

  static Stream<Vector> quotas() throws IOException {
    return vectors("QUOTA");
  }

  private static Stream<Vector> vectors(String kind) throws IOException {
    List<String> lines = Files.readAllLines(VECTORS);
    List<String> columns = Arrays.asList(lines.getFirst().split(","));
    return lines.stream()
        .skip(1)
        .map(
            line -> {
              String[] cells = line.split(",", -1);
              assertThat(cells).as(line).hasSameSizeAs(columns);
              Map<String, String> named = new HashMap<>();
              for (int place = 0; place < cells.length; place++) {
                named.put(columns.get(place), cells[place]);
              }
              return new Vector(named);
            })
        .filter(vector -> vector.text("kind").equals(kind));
  }

  private static String usedAfter(Rated rated, UUID limit) {
    return rated.counted().stream()
        .filter(counted -> counted.limit().equals(limit))
        .map(counted -> counted.usedAfter().toString())
        .collect(Collectors.joining());
  }

  private static String amountOf(Hold hold) {
    return switch (hold) {
      case UnitHold units -> Long.toString(units.units());
      case MoneyHold money -> money.amount().toString();
    };
  }
}
