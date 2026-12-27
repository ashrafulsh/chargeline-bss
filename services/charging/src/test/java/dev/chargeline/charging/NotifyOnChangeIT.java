package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import dev.chargeline.charging.application.Notices;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.TestCertificates;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class NotifyOnChangeIT extends NetworkTest {

  private static final String START = "2027-01-05T10:00:00Z";
  private static final Duration ALL_TRIES = Duration.ofSeconds(90);
  private static final Duration SLOW = Duration.ofSeconds(4);
  private static final String AGAIN = " REAUTHORIZATION";
  private static final String STOP = " ABORT_CHARGING";
  private static final List<String> CALLS = new CopyOnWriteArrayList<>();
  private static final HttpServer NETWORK = network();

  @Autowired Notices notices;
  @Autowired MeterRegistry metrics;
  private UUID account;
  private UUID line;
  private Item plan;

  @DynamicPropertySource
  static void theReceiverIsAllowed(DynamicPropertyRegistry settings) {
    settings.add("chargeline.notify.allowed", () -> "127.0.0.1:" + NETWORK.getAddress().getPort());
  }

  @BeforeEach
  void aLineWithData() {
    itIs(START);
    owner().update("delete from session_notice");
    CALLS.clear();
    mayBeCalled(networkFunction);
    plan = main(plan("0.00", 1024), JANUARY);
    account = account("PREPAID");
    topUp(account, "5.00");
    line = line(account, plan);
  }

  @Test
  void aNewPlanIsToldToEachOpenSession() {
    session(line, 1, "/ok/one");
    session(line, 2, "/ok/two");
    Reply closed = session(line, 3, "/ok/three");
    release(closed, report(2));

    changePlan();

    await()
        .atMost(PATIENCE)
        .untilAsserted(
            () ->
                assertThat(CALLS).containsExactlyInAnyOrder("/ok/one" + AGAIN, "/ok/two" + AGAIN));
    waitFor("TOLD 1 204", "TOLD 1 204");
    assertThat(sessions(line)).containsExactlyInAnyOrder("OPEN 1", "OPEN 1", "RELEASED 2");
  }

  @Test
  void aChangeThatTheNetworkDoesNotFeelIsNotTold() {
    session(line, 1, "/ok/one");

    lineIs(account, line, "ACTIVE", plan);
    topUp(account, "10.00");

    assertThat(notices()).isEmpty();
  }

  @Test
  void theEndOfALineEndsItsSessions() {
    session(line, 1, "/ok/one");
    session(line, 2, "/ok/two");

    lineIs(account, line, "TERMINATED", plan.until(START));

    waitFor("TOLD 1 204", "TOLD 1 204");
    assertThat(CALLS).containsExactlyInAnyOrder("/ok/one" + STOP, "/ok/two" + STOP);
    assertThat(sessions(line)).containsExactly("ABORTED 1", "ABORTED 1");
    assertThat(reasons()).containsExactly("LINE_ENDED", "LINE_ENDED");
    assertThat(allowance(line)).startsWith("0 0 ");
    assertThat(active(line)).isZero();
    everythingAddsUp();
  }

  @Test
  void aBlockedLineLosesItsSessions() {
    session(line, 1, "/ok/one");

    ObjectNode facts = lineFacts(account, line, "ACTIVE", plan).put("suspended", true);
    hears("charging-accounts", event("subscription.changed", account, facts));

    waitFor("TOLD 1 204");
    assertThat(CALLS).containsExactly("/ok/one" + STOP);
    assertThat(reasons()).containsExactly("LINE_BARRED");
    JsonNode seen = seen(line);
    assertThat(seen.at("/session/abortReason").asString()).isEqualTo("LINE_BARRED");
    assertThat(seen.at("/session").has("expiresAt")).isFalse();
    assertThat(seen.at("/notices/0/kind").asString()).isEqualTo("ABORT_CHARGING");
  }

  @Test
  void aClosedAccountLosesItsSessions() {
    session(line, 1, "/ok/one");

    hears(
        "charging-accounts",
        event("account.changed", account, accountFacts(account, "PREPAID").put("state", "CLOSED")));

    waitFor("TOLD 1 204");
    assertThat(CALLS).containsExactly("/ok/one" + STOP);
    assertThat(sessions(line)).containsExactly("ABORTED 1");
    assertThat(reasons()).containsExactly("ACCOUNT_CLOSED");
    assertThat(active(line)).isZero();
  }

  @Test
  void aSessionWithoutAnAddressEndsAtOnce() {
    open(line);

    lineIs(account, line, "TERMINATED", plan.until(START));

    assertThat(sessions(line)).containsExactly("ABORTED 1");
    assertThat(allowance(line)).startsWith("0 0 ");
    assertThat(notices()).isEmpty();
  }

  @Test
  void moneyIsToldToASessionThatHadItsLastQuota() {
    UUID poor = lineWith("0.00", 5, false, "0");
    session(poor, 1, "/ok/poor");
    session(line, 2, "/ok/rich");

    topUp(accountOf(poor), "10.00");

    waitFor("TOLD 1 204");
    assertThat(CALLS).containsExactly("/ok/poor" + AGAIN);
  }

  @Test
  void moreDataIsToldToASessionThatHadItsLastQuota() {
    UUID poor = lineWith("0.00", 5, false, "0");
    session(poor, 1, "/ok/poor");
    String changes = API + "/balance-changes";
    UUID allowance =
        owner()
            .queryForObject(
                "select id from bucket where account_id = ? and kind = 'ALLOWANCE'",
                UUID.class,
                accountOf(poor));
    Answer asked =
        post(
            person("nadia.agent", "agent"),
            API + "/accounts/" + accountOf(poor) + "/balance-changes",
            Map.of(
                "bucketId",
                allowance,
                "amount",
                String.valueOf(100 * MIB),
                "reasonCode",
                "GOODWILL",
                "note",
                "Two days without data"));

    Answer approved =
        post(
            person("otto.supervisor", "agent-supervisor"),
            changes + "/" + asked.text("id") + "/approve",
            null);

    assertThat(approved.status()).as(String.valueOf(approved.body())).isEqualTo(200);
    waitFor("TOLD 1 204");
    assertThat(CALLS).containsExactly("/ok/poor" + AGAIN);
  }

  @Test
  void moneyThatComesBackIsToldToASessionThatHadItsLastQuota() {
    UUID poor = lineWith("0.00", 5, false, "0");
    UUID payer = accountOf(poor);
    UUID item = UUID.randomUUID();
    topUp(payer, "5.99");
    Answer bought = purchase(item, payer, poor, addOn("4.99", 5120));
    assertThat(bought.status()).as(String.valueOf(bought.body())).isEqualTo(201);
    session(poor, 1, "/ok/poor");

    assertThat(cancel(item, payer, poor).status()).isEqualTo(200);

    waitFor("TOLD 1 204");
    assertThat(CALLS).containsExactly("/ok/poor" + AGAIN);
  }

  @Test
  void aReportThatEndsItsSessionSaysWhy() {
    Reply created = session(line, 1, "/ok/one");
    owner().update("update charged_subscription set state = 'TERMINATED' where id = ?", line);

    update(created, asking(using(report(2), 10, 1, MIB), 10));

    assertThat(sessions(line)).containsExactly("ABORTED 2");
    assertThat(reasons()).containsExactly("LINE_ENDED");
  }

  @Test
  void aStoppedSessionThatTheNetworkLostKeepsItsReason() {
    session(line, 1, "/gone/one");

    lineIs(account, line, "TERMINATED", plan.until(START));

    waitFor("UNKNOWN 1 404");
    assertThat(reasons()).containsExactly("LINE_ENDED");
  }

  @Test
  void aNoticeThatFindsNoPlaceIsGivenUp() {
    session(line, 1, "/slow/1");
    session(line, 2, "/slow/2");
    changePlan();
    await().atMost(PATIENCE).until(() -> CALLS.size() == 2);
    UUID waiting = UUID.randomUUID();
    owner()
        .update(
            "insert into session_notice (id, tenant_id, session_id, kind, reason, asked_at)"
                + " select ?, tenant_id, id, 'REAUTHORIZATION', 'OFFERS_CHANGED', now()"
                + " from charging_session where subscription_id = ? limit 1",
            waiting,
            line);

    TenantContext.call(
        operator,
        () -> {
          notices.deliver(
              new Notices.Job(waiting, networkFunction, Instant.parse(START).minusSeconds(1801)));
          return null;
        });

    assertThat(notices()).contains("UNHEARD 0 -");
    waitFor("UNHEARD 0 -", "TOLD 1 204", "TOLD 1 204");
  }

  @Test
  void theFirstFailureIsSeenByTheAlert() {
    for (String type : List.of("REAUTHORIZATION", "ABORT_CHARGING")) {
      for (String result : List.of("UNHEARD", "REFUSED")) {
        assertThat(metrics.find("cl.notify").tags("type", type, "result", result).counter())
            .as(type + " " + result)
            .isNotNull();
      }
    }
  }

  @Test
  void aSessionThatTheNetworkDoesNotKnowIsClosed() {
    session(line, 1, "/gone/one");

    changePlan();

    waitFor("UNKNOWN 1 404");
    assertThat(sessions(line)).containsExactly("ABORTED 1");
    assertThat(reasons()).containsExactly("UNKNOWN_TO_NETWORK");
    assertThat(active(line)).isZero();
    everythingAddsUp();
  }

  @Test
  void aNetworkThatFailsIsAskedFiveTimes() {
    session(line, 1, "/broken/one");

    changePlan();

    waitFor("WAITING 1 500");
    waitFor("UNHEARD 5 500");
    JsonNode seen = seen(line);
    assertThat(seen.at("/session/expiresAt").asString()).isEqualTo("2027-01-05T11:05:00Z");
    assertThat(seen.at("/session").has("abortReason")).isFalse();
    assertThat(seen.at("/notices/0/kind").asString()).isEqualTo("REAUTHORIZATION");
    assertThat(seen.at("/notices/0/reason").asString()).isEqualTo("OFFERS_CHANGED");
    assertThat(seen.at("/notices/0/state").asString()).isEqualTo("UNHEARD");
    assertThat(seen.at("/notices/0/tries").asInt()).isEqualTo(5);
    assertThat(seen.at("/notices/0/lastStatus").asInt()).isEqualTo(500);
    assertThat(CALLS).hasSize(5);
    assertThat(sessions(line)).containsExactly("OPEN 1");
  }

  @Test
  void anAddressThatIsNoLongerRegisteredIsNotCalled() {
    session(line, 1, "/ok/one");
    owner()
        .update(
            "update nf_registration set notify_prefix = 'https://smf.example/' where client_id = ?",
            networkFunction);

    changePlan();

    waitFor("REFUSED 1 -");
    assertThat(CALLS).isEmpty();
  }

  @Test
  void aNoticeForAClosedSessionDoesNothing() {
    Reply created = session(line, 1, "/ok/one");
    release(created, report(2));
    UUID notice = UUID.randomUUID();
    owner()
        .update(
            "insert into session_notice (id, tenant_id, session_id, kind, reason, asked_at)"
                + " select ?, tenant_id, id, 'REAUTHORIZATION', 'OFFERS_CHANGED', now()"
                + " from charging_session where subscription_id = ?",
            notice,
            line);

    TenantContext.call(
        operator,
        () -> {
          notices.deliver(new Notices.Job(notice, networkFunction, Instant.parse(START)));
          return null;
        });

    assertThat(notices()).containsExactly("NEEDLESS 0 -");
    assertThat(CALLS).isEmpty();
  }

  @Test
  void fiftySessionsTakeNoMoreRoundTripsThanOne() {
    UUID crowded = account("PREPAID");
    Item theirs = main(plan("0.00", 20_480), JANUARY);
    UUID crowd = line(crowded, theirs);
    session(line, 1, "/ok/one");
    open(line, 2);
    for (int one = 1; one <= 50; one++) {
      session(crowd, 100 + one, "/ok/" + one);
      open(crowd, 200 + one);
    }

    int few = trips.during(() -> lineIs(account, line, "TERMINATED", plan.until(START)));
    int many = trips.during(() -> lineIs(crowded, crowd, "TERMINATED", theirs.until(START)));

    assertThat(many).as(String.join("\n", trips.seen())).isEqualTo(few);
    assertThat(notices()).hasSize(51);
    await()
        .atMost(PATIENCE)
        .untilAsserted(() -> assertThat(sessions(crowd)).hasSize(100).containsOnly("ABORTED 1"));
  }

  @Test
  void aQuickNetworkHearsManyNoticesWithoutAPause() {
    Item large = main(plan("0.00", 20_480), JANUARY);
    UUID crowd = line(account, large);
    for (int one = 1; one <= 50; one++) {
      session(crowd, one, "/ok/" + one);
    }

    lineIs(account, crowd, "TERMINATED", large.until(START));

    await()
        .atMost(Duration.ofSeconds(8))
        .untilAsserted(() -> assertThat(sessions(crowd)).hasSize(50).containsOnly("ABORTED 1"));
    assertThat(CALLS).hasSize(50);
  }

  @Test
  void aSlowNetworkDelaysNoOther() {
    for (int session = 1; session <= 12; session++) {
      session(line, session, "/slow/" + session);
    }
    String other = register(operator, TestCertificates.CLIENT, true);
    mayBeCalled(other);
    Item theirPlan = main(plan.offer(), JANUARY);
    UUID theirs = line(account, theirPlan);
    networkFunction = other;
    session(theirs, 99, "/ok/other");
    changePlan();
    await().atMost(PATIENCE).until(() -> CALLS.stream().anyMatch(call -> call.startsWith("/slow")));

    lineIs(account, theirs, "TERMINATED", theirPlan.until(START));

    await()
        .atMost(SLOW.minusSeconds(1))
        .untilAsserted(() -> assertThat(CALLS).contains("/ok/other" + STOP));
  }

  private JsonNode seen(UUID one) {
    String session =
        owner()
            .queryForObject(
                "select id::text from charging_session where subscription_id = ?",
                String.class,
                one);
    return get(person("nadia.agent", "agent"), API + "/sessions/" + session).body();
  }

  private void changePlan() {
    lineIs(account, line, "ACTIVE", plan.until(START), main(plan("0.00", 2048), START));
  }

  private Reply session(UUID one, long chargingId, String path) {
    Reply created =
        send(
            BASE,
            withId(asking(report(1), 10), chargingId)
                .put("subscriberIdentifier", subscriber(one))
                .put("notifyUri", address() + path));
    assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
    return created;
  }

  private void waitFor(String... results) {
    await()
        .atMost(ALL_TRIES)
        .untilAsserted(() -> assertThat(notices()).containsExactlyInAnyOrder(results));
  }

  private List<String> notices() {
    return owner()
        .queryForList(
            "select state || ' ' || tries || ' ' || coalesce(last_status::text, '-')"
                + " from session_notice where tenant_id = ?",
            String.class,
            operator);
  }

  private List<String> reasons() {
    return owner()
        .queryForList(
            "select abort_reason from charging_session where subscription_id = ?",
            String.class,
            line);
  }

  private static void mayBeCalled(String client) {
    owner()
        .update(
            "update nf_registration set notify_prefix = ? where client_id = ?",
            address() + "/",
            client);
  }

  private static String address() {
    return "http://127.0.0.1:" + NETWORK.getAddress().getPort();
  }

  private static HttpServer network() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext(
          "/",
          call -> {
            String path = call.getRequestURI().getPath();
            CALLS.add(
                path
                    + " "
                    + JSON.readTree(
                            new String(
                                call.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                        .get("notificationType")
                        .asString());
            if (path.startsWith("/slow")) {
              pause();
            }
            call.sendResponseHeaders(
                path.startsWith("/gone") ? 404 : path.startsWith("/broken") ? 500 : 204, -1);
            call.close();
          });
      server.start();
      return server;
    } catch (IOException failed) {
      throw new java.io.UncheckedIOException(failed);
    }
  }

  private static void pause() {
    try {
      Thread.sleep(SLOW);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }
}
