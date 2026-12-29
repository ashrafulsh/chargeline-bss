package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.charging.application.Records;
import dev.chargeline.charging.application.Sweeper;
import dev.chargeline.charging.domain.Match;
import dev.chargeline.charging.domain.SessionOutcome.Work;
import dev.chargeline.charging.domain.UsageRecord;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Envelope;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.TestCertificates;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

abstract class NetworkTest extends ApiTest {

  record Reply(int status, String location, JsonNode body) {

    String cause() {
      return body.get("cause").asString();
    }
  }

  static final String SCOPE = "nchf-convergedcharging";
  static final String BASE = "/nchf-convergedcharging/v3/chargingdata";

  private static final TestCertificates CERTIFICATES = certificates();
  private static final Map<String, HttpClient> CLIENTS = new ConcurrentHashMap<>();

  private static volatile int port;

  @Autowired Records records;
  @Autowired Sweeper sweeper;
  String networkFunction;

  @DynamicPropertySource
  static void theNetworkPortIsOpen(DynamicPropertyRegistry settings) {
    int free = freePort();
    settings.add("chargeline.sweeper.enabled", () -> false);
    settings.add("chargeline.nchf.enabled", () -> true);
    settings.add("chargeline.nchf.port", () -> free);
    settings.add("chargeline.nchf.bundle", () -> "test");
    settings.add("spring.ssl.bundle.jks.test.key.alias", () -> TestCertificates.SERVER);
    for (String kind : List.of("keystore", "truststore")) {
      String store = "spring.ssl.bundle.jks.test." + kind;
      settings.add(
          store + ".location",
          () ->
              (kind.equals("keystore") ? CERTIFICATES.keyStore() : CERTIFICATES.trustStore())
                  .toUri()
                  .toString());
      settings.add(store + ".password", CERTIFICATES::password);
      settings.add(store + ".type", () -> "PKCS12");
    }
  }

  @BeforeEach
  void thePortOfThisContext(@Value("${chargeline.nchf.port}") int open) {
    port = open;
  }

  @BeforeEach
  void aNetworkFunction() {
    networkFunction = register(operator, TestCertificates.CLIENT, true);
  }

  static String register(UUID operator, String certificate, boolean filesToo) {
    String client = "nf-" + UUID.randomUUID();
    owner()
        .update(
            """
            insert into nf_registration
              (client_id, tenant_id, nf_name, node_functionality, cert_subject, notify_prefix, files_too)
            values (?, ?, 'Test SMF', 'SMF', ?, 'https://127.0.0.1:1/', ?)
            """,
            client,
            operator,
            "CN=" + certificate,
            filesToo);
    return client;
  }

  static String networkToken(String client) {
    return networkToken(Map.of("azp", client));
  }

  static String networkToken(Map<String, Object> changes) {
    Map<String, Object> claims =
        new java.util.HashMap<>(Map.of("aud", "chargeline-nchf", "scope", SCOPE));
    claims.putAll(changes);
    return LocalServices.identity().token(claims);
  }

  static ObjectNode report(int sequence) {
    ObjectNode report =
        JSON.createObjectNode()
            .put("invocationTimeStamp", "2027-01-05T10:00:00Z")
            .put("invocationSequenceNumber", sequence);
    report
        .putObject("nfConsumerIdentification")
        .put("nFName", "0197a000-0000-7000-8000-0000000000f1")
        .put("nodeFunctionality", "SMF");
    report.putObject("pDUSessionChargingInformation").put("chargingId", 4711);
    return report;
  }

  static ObjectNode asking(ObjectNode report, int group) {
    usageOf(report, group).putObject("requestedUnit");
    return report;
  }

  static ObjectNode using(ObjectNode report, int group, long sequence, long bytes) {
    usageOf(report, group)
        .withArray("usedUnitContainer")
        .addObject()
        .put("localSequenceNumber", sequence)
        .put("totalVolume", bytes);
    return report;
  }

  static ObjectNode withId(ObjectNode report, Long chargingId) {
    ObjectNode information = (ObjectNode) report.get("pDUSessionChargingInformation");
    if (chargingId == null) {
      information.remove("chargingId");
    } else {
      information.put("chargingId", chargingId);
    }
    return report;
  }

  static ObjectNode sentAt(ObjectNode report, Instant moment) {
    return report.put("invocationTimeStamp", moment.toString());
  }

  static ObjectNode message(UUID line, Long chargingId, Instant sent, Instant happened) {
    ObjectNode report =
        sentAt(withId(report(0), chargingId), sent)
            .put("subscriberIdentifier", subscriber(line))
            .put("oneTimeEvent", true)
            .put("oneTimeEventType", "IEC");
    ObjectNode used =
        usageOf(report, 40)
            .withArray("usedUnitContainer")
            .addObject()
            .put("localSequenceNumber", 1)
            .put("serviceSpecificUnits", 1);
    if (happened != null) {
      used.put("triggerTimestamp", happened.toString());
    }
    return report;
  }

  Work recorded(
      UUID line, Long chargingId, int group, long units, Instant start, Instant end, boolean last) {
    Match.Kind kind = group == 40 ? Match.Kind.EVENT : Match.Kind.SESSION;
    return inside(
        () ->
            records
                .book(
                    List.of(
                        new UsageRecord(
                            freshUsageKey(),
                            line,
                            chargingId == null ? null : chargingId.toString(),
                            kind,
                            group,
                            units,
                            start,
                            end,
                            last)))
                .getFirst()
                .work());
  }

  static String freshUsageKey() {
    return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
  }

  static ObjectNode usage(UUID line, String id, int group, long units, Instant start, Instant end) {
    return JSON.createObjectNode()
        .put("accountId", accountOf(line).toString())
        .put("subscriptionId", line.toString())
        .put("usageKey", freshUsageKey())
        .put("source", "TT-PGW-01")
        .put("recordId", id)
        .put("part", 1)
        .put("isFinal", true)
        .put("ratingGroup", group)
        .put("startAt", start.toString())
        .put("endAt", end.toString())
        .put("eventDay", start.toString().substring(0, 10))
        .put("units", units)
        .put("chargingId", id)
        .put("overlapsLive", true)
        .put("receivedAt", "2027-01-05T10:00:00Z");
  }

  void arrives(ObjectNode... usages) {
    hears(
        "charging-records",
        Stream.of(usages)
            .map(
                usage ->
                    event(
                        "usage.normalized",
                        UUID.fromString(usage.get("accountId").asString()),
                        usage))
            .toArray(Envelope[]::new));
  }

  List<String> outcomes(UUID line) {
    return owner()
        .queryForList(
            "select o.outcome || ' ' || o.units from record_outcome o"
                + " join usage_match m on m.tenant_id = o.tenant_id and m.id = o.match_id"
                + " where m.subscription_id = ? order by m.from_at, o.outcome",
            String.class,
            line);
  }

  String money(UUID line) {
    return owner()
        .queryForObject(
            "select coalesce(sum(net), 0)::numeric(19, 6)::text from charge"
                + " where subscription_id = ? and rating_group is not null",
            String.class,
            line);
  }

  long charged(UUID line) {
    return owner()
        .queryForObject(
            "select coalesce(sum(units), 0)::bigint from charge"
                + " where subscription_id = ? and rating_group is not null",
            Long.class,
            line);
  }

  int charges(UUID line) {
    return owner()
        .queryForObject(
            "select count(*) from charge where subscription_id = ? and rating_group is not null",
            Integer.class,
            line);
  }

  Reply untilTaken(String path, JsonNode report) {
    Reply reply = send(path, report);
    while (reply.status() == 429) {
      reply = send(path, report);
    }
    return reply;
  }

  private static ObjectNode usageOf(ObjectNode report, int group) {
    ArrayNode usages = report.withArray("multipleUnitUsage");
    for (JsonNode usage : usages) {
      if (usage.get("ratingGroup").asInt() == group) {
        return (ObjectNode) usage;
      }
    }
    return usages.addObject().put("ratingGroup", group);
  }

  UUID lineWith(String monthly, long mebibytes, boolean shareable, String topUp) {
    return lineOf("PREPAID", monthly, mebibytes, shareable, topUp);
  }

  UUID lineOf(String kind, String monthly, long mebibytes, boolean shareable, String topUp) {
    UUID offer = UUID.randomUUID();
    ObjectNode facts = offerFacts(offer, "RECURRING", monthly, mebibytes, "CYCLE", shareable);
    if (mebibytes == 0) {
      facts.putArray("allowances");
    }
    price(facts, 20, "BYTE", "0.002", 102400);
    price(facts, 40, "MESSAGE", "0.05", 1);
    hears("charging-offers", event("offering.published", offer, facts));
    UUID account = account(kind);
    if (new BigDecimal(topUp).signum() > 0) {
      topUp(account, topUp);
    }
    return line(account, main(offer, JANUARY));
  }

  static void price(ObjectNode facts, int group, String unit, String amount, long stepUnits) {
    facts
        .withArray("prices")
        .addObject()
        .put("kind", "USAGE")
        .put("ratingGroup", group)
        .put("unit", unit)
        .put("pricePerStep", amount)
        .put("stepUnits", stepUnits)
        .put("minimumUnits", 0)
        .put("taxCategory", "DEMO-STD");
  }

  static String subscriber(UUID line) {
    return "imsi-%015d".formatted(Math.floorMod(line.hashCode(), 1_000_000_000));
  }

  static UUID accountOf(UUID line) {
    return owner()
        .queryForObject(
            "select account_id from charged_subscription where id = ?", UUID.class, line);
  }

  Reply send(String path, JsonNode report) {
    return send(TestCertificates.CLIENT, networkToken(networkFunction), path, report.toString());
  }

  static Reply send(String certificate, String token, String path, String body) {
    return sendTo("https://localhost:" + port + path, certificate, token, body);
  }

  static Reply sendTo(String address, String certificate, String token, String body) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(address))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(body));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return send(certificate, request.build());
  }

  static Reply send(String certificate, HttpRequest request) {
    try {
      HttpResponse<String> answer =
          CLIENTS
              .computeIfAbsent(certificate, NetworkTest::client)
              .send(request, BodyHandlers.ofString());
      return new Reply(
          answer.statusCode(),
          answer.headers().firstValue("Location").orElse(null),
          answer.body().isEmpty() ? null : JSON.readTree(answer.body()));
    } catch (IOException failed) {
      throw new java.io.UncheckedIOException(failed);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }

  Reply open(UUID line) {
    return open(line, 4711);
  }

  Reply open(UUID line, long chargingId) {
    Reply created =
        send(
            BASE,
            withId(asking(report(1), 10), chargingId)
                .put("subscriberIdentifier", subscriber(line)));
    assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
    return created;
  }

  Reply update(Reply created, JsonNode report) {
    return send(created.location() + "/update", report);
  }

  Reply release(Reply created, JsonNode report) {
    return send(created.location() + "/release", report);
  }

  static JsonNode group(Reply reply) {
    return reply.body().at("/multipleUnitInformation/0");
  }

  static long granted(Reply reply) {
    assertThat(reply.body().at("/multipleUnitInformation/0/grantedUnit/totalVolume").isNumber())
        .as(String.valueOf(reply.body()))
        .isTrue();
    return reply.body().at("/multipleUnitInformation/0/grantedUnit/totalVolume").asLong();
  }

  String allowance(UUID line) {
    return owner()
        .queryForObject(
            "select trunc(used) || ' ' || trunc(reserved) || ' ' || trunc(granted - used - reserved)"
                + " from bucket where account_id = ? and kind = 'ALLOWANCE'",
            String.class,
            accountOf(line));
  }

  static void used(UUID line, String kind, String amount) {
    owner()
        .update(
            """
            with changed as (
              update bucket set used = used + ?::numeric where account_id = ? and kind = ?
              returning tenant_id, id)
            insert into balance_entry (tenant_id, bucket_id, kind, d_used, ref_type, ref_id)
            select tenant_id, id, 'SETTLE', ?::numeric, 'CHARGE', gen_random_uuid()::text
              from changed
            """,
            amount,
            accountOf(line),
            kind,
            amount);
  }

  String purse(UUID line) {
    return owner()
        .queryForObject(
            "select granted || ' ' || used || ' ' || reserved"
                + " from bucket where account_id = ? and kind = 'WALLET'",
            String.class,
            accountOf(line));
  }

  List<String> sessions(UUID line) {
    return owner()
        .queryForList(
            "select state || ' ' || last_seq from charging_session where subscription_id = ?",
            String.class,
            line);
  }

  int active(UUID line) {
    return owner()
        .queryForObject(
            "select count(*) from reservation r join charging_session s on s.id = r.session_id"
                + " where s.subscription_id = ? and r.state = 'ACTIVE' and r.rating_group = 10",
            Integer.class,
            line);
  }

  List<String> unfunded() {
    return owner()
        .queryForList(
            "select reason || ' ' || trunc(units) from unfunded_usage where tenant_id = ?"
                + " order by reason",
            String.class,
            operator);
  }

  List<String> anomalies(UUID line) {
    return owner()
        .queryForList(
            "select unnest(anomalies) from charging_session where subscription_id = ? order by 1",
            String.class,
            line);
  }

  boolean sweep() {
    return TenantContext.call(
        operator,
        () -> {
          sweeper.workForOne();
          return true;
        });
  }

  static int port() {
    return port;
  }

  private static HttpClient client(String certificate) {
    try {
      return HttpClient.newBuilder()
          .sslContext(CERTIFICATES.contextOf(certificate.isEmpty() ? null : certificate))
          .connectTimeout(Duration.ofSeconds(5))
          .build();
    } catch (Exception failed) {
      throw new IllegalStateException(failed);
    }
  }

  private static TestCertificates certificates() {
    try {
      return new TestCertificates(Path.of("target", "network-certificates"));
    } catch (Exception failed) {
      throw new IllegalStateException(failed);
    }
  }

  static int freePort() {
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return socket.getLocalPort();
    } catch (IOException failed) {
      throw new java.io.UncheckedIOException(failed);
    }
  }
}
