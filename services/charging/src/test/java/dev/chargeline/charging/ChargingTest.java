package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.application.PeriodKeeper;
import dev.chargeline.charging.application.Periods;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.messaging.EventConsumer;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.test.EventContract;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.RoundTrips;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {
      "chargeline.charging.renewal-pause=1h",
      "chargeline.charging.warm-up=0s",
      "chargeline.markers.enabled=false"
    })
@AutoConfigureRestTestClient
@Import(RoundTrips.class)
@ContextConfiguration(initializers = LocalServices.class)
abstract class ChargingTest {

  static final JsonMapper JSON = JsonMapper.shared();
  static final Duration PATIENCE = Duration.ofSeconds(20);
  static final EventTopic ACCOUNTS = EventTopic.kept("commerce.account.v1", Duration.ofDays(30));
  static final EventTopic RECEIVABLES =
      EventTopic.kept("billing.receivable.v1", Duration.ofDays(45));
  static final long MIB = 1L << 20;
  static final String JANUARY = "2026-12-31T23:00:00Z";
  static final String SIXTEENTH = "2027-01-16T09:00:00Z";
  static final String FEBRUARY = "2027-01-31T23:00:00Z";

  private static final MovableClock CLOCK = new MovableClock();

  static final class MovableClock extends Clock {

    private volatile Instant fixed;

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return fixed == null ? Instant.now() : fixed;
    }
  }

  @TestConfiguration
  static class Surroundings {

    @Bean
    @Primary
    Clock movableClock() {
      return CLOCK;
    }

    @Bean
    EventTopic offersOfCommerce() {
      return EventTopic.compacted("commerce.catalog.v1");
    }

    @Bean
    EventTopic accountsOfCommerce() {
      return ACCOUNTS;
    }

    @Bean
    EventTopic usageOfMediation() {
      return EventTopic.kept("mediation.usage.v1", Duration.ofDays(14));
    }

    @Bean
    EventTopic receivablesOfBilling() {
      return RECEIVABLES;
    }
  }

  record Item(UUID id, String role, UUID offer, String from, String to) {

    Item until(String end) {
      return new Item(id, role, offer, from, end);
    }
  }

  @Autowired RestTestClient client;
  @Autowired RoundTrips trips;
  @Autowired JdbcClient database;
  @Autowired TransactionTemplate transaction;
  @Autowired List<EventConsumer> consumers;
  @Autowired Periods periods;
  @Autowired PeriodKeeper keeper;
  UUID operator;
  private final Map<UUID, Integer> versions = new HashMap<>();

  @BeforeEach
  void aNewOperator() {
    operator = UUID.randomUUID();
    owner()
        .update(
            "insert into tenant (id, slug, name, currency, zone, number_prefix)"
                + " values (?, ?, 'Test', 'EUR', 'Europe/Berlin', 'TT')",
            operator,
            "t" + operator.toString().substring(0, 13));
  }

  @AfterEach
  void theRealTime() {
    CLOCK.fixed = null;
    LocalServices.resumeAll();
  }

  static void itIs(String moment) {
    CLOCK.fixed = Instant.parse(moment);
  }

  static JdbcTemplate owner() {
    return new JdbcTemplate(
        new DriverManagerDataSource(
            LocalServices.postgres().url("charging"),
            "postgres",
            LocalServices.postgres().superuserPassword()));
  }

  <T> T inside(Supplier<T> work) {
    return TenantContext.call(operator, () -> transaction.execute(status -> work.get()));
  }

  void doInside(Runnable work) {
    inside(
        () -> {
          work.run();
          return null;
        });
  }

  void renew() {
    TenantContext.call(
        operator,
        () -> {
          keeper.workForOne();
          return null;
        });
  }

  Envelope event(String type, UUID key, ObjectNode data) {
    EventContract.check(type, 1, data);
    return new Envelope(
        UUID.randomUUID(), type, 1, operator, CLOCK.instant(), key.toString(), data);
  }

  void hears(String consumer, Envelope... events) {
    EventConsumer listener =
        consumers.stream().filter(one -> one.name().equals(consumer)).findFirst().orElseThrow();
    doInside(() -> listener.handle(List.of(events)));
  }

  UUID plan(String monthly, long mebibytes) {
    return plan(monthly, mebibytes, false);
  }

  UUID plan(String monthly, long mebibytes, boolean shareable) {
    return offer("RECURRING", monthly, mebibytes, "CYCLE", shareable);
  }

  UUID addOn(String once, long mebibytes) {
    return offer("ONE_TIME", once, mebibytes, "ADDON_CYCLE", false);
  }

  private UUID offer(
      String priceKind, String amount, long mebibytes, String validity, boolean shareable) {
    UUID version = UUID.randomUUID();
    hears(
        "charging-offers",
        event(
            "offering.published",
            version,
            offerFacts(version, priceKind, amount, mebibytes, validity, shareable)));
    return version;
  }

  static ObjectNode offerFacts(
      UUID version,
      String priceKind,
      String amount,
      long mebibytes,
      String validity,
      boolean shareable) {
    return (ObjectNode)
        JSON.readTree(
            """
            {"versionId":"%s","offeringId":"%s","code":"TT-1","kind":"%s","number":1,"revision":2,
             "state":"PUBLISHED","name":"Plan of %s","description":"A plan","speedProfile":"MB-50",
             "sellableFrom":"2026-07-01T00:00:00Z","channels":["STAFF"],"segments":["CONSUMER"],
             "requiresCodes":[],"currency":"EUR",
             "prices":[
               {"kind":"%s","pricePerStep":"%s","taxCategory":"DEMO-STD"},
               {"kind":"USAGE","ratingGroup":10,"unit":"BYTE","pricePerStep":"0.001",
                "stepUnits":102400,"minimumUnits":0,"taxCategory":"DEMO-STD"}],
             "allowances":[
               {"ratingGroups":[10],"unit":"BYTE","amount":%d,"validity":"%s","priority":20,
                "shareable":%b,"stopWhenEmpty":false}],
             "publishedAt":"2026-07-01T00:00:00Z"}
            """
                .formatted(
                    version,
                    UUID.randomUUID(),
                    priceKind.equals("ONE_TIME") ? "ADDON" : "POSTPAID",
                    amount,
                    priceKind,
                    amount,
                    mebibytes * MIB,
                    validity,
                    shareable));
  }

  UUID account(String kind) {
    UUID account = UUID.randomUUID();
    hears("charging-accounts", event("account.created", account, accountFacts(account, kind)));
    return account;
  }

  ObjectNode accountFacts(UUID account, String kind) {
    ObjectNode facts =
        (ObjectNode)
            JSON.readTree(
                """
                {"accountId":"%s","customerId":"%s","customerName":"Mira Thorne","version":%d,
                 "number":"TT-1","kind":"%s","currency":"EUR","zone":"Europe/Berlin","cycleDay":1,
                 "paymentTermsDays":14,"segment":"CONSUMER","state":"OPEN",
                 "openedAt":"2026-10-01T00:00:00Z"}
                """
                    .formatted(
                        account,
                        new UUID(account.getMostSignificantBits(), 0),
                        versions.merge(account, 1, Integer::sum),
                        kind));
    if (kind.equals("POSTPAID")) {
      facts.put("creditLimit", "200");
    }
    return facts;
  }

  UUID line(UUID account, Item... items) {
    UUID line = UUID.randomUUID();
    lineIs(account, line, "ACTIVE", items);
    return line;
  }

  void lineIs(UUID account, UUID line, String state, Item... items) {
    hears(
        "charging-accounts",
        event(
            state.equals("TERMINATED") ? "subscription.terminated" : "subscription.changed",
            account,
            lineFacts(account, line, state, items)));
  }

  ObjectNode lineFacts(UUID account, UUID line, String state, Item... items) {
    int number = Math.floorMod(line.hashCode(), 1_000_000_000);
    ObjectNode facts =
        (ObjectNode)
            JSON.readTree(
                """
                {"subscriptionId":"%s","accountId":"%s","customerId":"%s","version":%d,
                 "state":"%s","suspended":false,"restriction":"NONE","supi":"imsi-%015d",
                 "msisdn":"+999%09d","effectiveAt":"2027-01-01T00:00:00Z",
                 "effectiveLocalDate":"2027-01-01","activatedAt":"2027-01-01T00:00:00Z"}
                """
                    .formatted(
                        line,
                        account,
                        new UUID(account.getMostSignificantBits(), 0),
                        2 + versions.merge(line, 1, Integer::sum),
                        state,
                        number,
                        number));
    if (state.equals("TERMINATED")) {
      facts.put("terminatedAt", "2027-01-20T00:00:00Z");
    }
    ArrayNode list = facts.putArray("items");
    for (Item item : items) {
      ObjectNode one =
          list.addObject()
              .put("itemId", item.id().toString())
              .put("role", item.role())
              .put("offeringVersionId", item.offer().toString())
              .put("from", item.from());
      if (item.to() != null) {
        one.put("to", item.to());
      }
    }
    return facts;
  }

  static Item main(UUID offer, String from) {
    return new Item(UUID.randomUUID(), "MAIN", offer, from, null);
  }

  static Item addOn(UUID offer, String from, String to) {
    return new Item(UUID.randomUUID(), "ADDON", offer, from, to);
  }

  ObjectNode payment(UUID payment, UUID account, String purpose, String amount) {
    return JSON.createObjectNode()
        .put("paymentId", payment.toString())
        .put("accountId", account.toString())
        .put("purpose", purpose)
        .put("amount", amount)
        .put("currency", "EUR")
        .put("capturedAt", "2027-01-01T00:00:00Z");
  }

  void topUp(UUID account, String amount) {
    UUID payment = UUID.randomUUID();
    hears(
        "charging-payments",
        event("payment.captured", account, payment(payment, account, "TOPUP", amount)));
  }

  BigDecimal wallet(UUID account) {
    return owner()
        .queryForObject(
            "select granted - used - reserved from bucket where account_id = ? and kind = 'WALLET'",
            BigDecimal.class,
            account);
  }

  List<String> allowances(UUID account) {
    return owner()
        .queryForList(
            """
            select trunc(granted / 1048576) || ' MiB '
                   || to_char(valid_from at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"') || ' '
                   || to_char(valid_to at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
              from bucket
             where account_id = ? and kind = 'ALLOWANCE'
             order by valid_from, valid_to, id
            """,
            String.class,
            account);
  }

  List<JsonNode> sent(String type) {
    return owner()
        .queryForList(
            "select payload::text from outbox_event where tenant_id = ? and type = ? and not held order by id",
            String.class,
            operator,
            type)
        .stream()
        .map(JSON::readTree)
        .peek(data -> EventContract.check(type, 1, data))
        .toList();
  }

  void everythingAddsUp() {
    assertThat(
            inside(
                () ->
                    database
                        .sql("select bucket_id || ' ' || fault from verify_buckets()")
                        .query(String.class)
                        .list()))
        .isEmpty();
  }

  <T> List<T> atTheSameTime(List<? extends java.util.concurrent.Callable<T>> work) {
    try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      List<T> results = new ArrayList<>();
      for (var done : threads.invokeAll(work)) {
        results.add(done.get());
      }
      return results;
    } catch (InterruptedException | java.util.concurrent.ExecutionException failed) {
      throw new IllegalStateException(failed);
    }
  }
}
