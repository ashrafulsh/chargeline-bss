package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class SessionVectorIT extends NetworkTest {

  private static final long TEN = 10 * MIB;

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void anAllowanceIsSharedOutToItsLastByte() {
    UUID line = lineWith("0.00", 25, false, "0");
    String subscriber = subscriber(line);

    Reply created = send(BASE, asking(report(1), 10).put("subscriberIdentifier", subscriber));
    assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
    assertThat(granted(created)).isEqualTo(TEN);
    assertThat(group(created).get("resultCode").asString()).isEqualTo("SUCCESS");
    assertThat(group(created).get("volumeQuotaThreshold").asLong()).isEqualTo(TEN / 5);
    assertThat(group(created).get("validityTime").asInt()).isEqualTo(3600);
    assertThat(group(created).get("quotaHoldingTime").asInt()).isEqualTo(900);
    assertThat(group(created).has("finalUnitIndication")).isFalse();
    assertThat(created.body().at("/invocationResult/failureHandling").asString())
        .isEqualTo("RETRY_AND_TERMINATE");
    assertThat(created.location()).startsWith(BASE + "/");
    assertThat(allowance(line)).isEqualTo("0 10485760 15728640");

    Reply second = update(created, asking(using(report(2), 10, 1, 9_437_184), 10));
    assertThat(granted(second)).isEqualTo(TEN);
    assertThat(allowance(line)).isEqualTo("9437184 10485760 6291456");

    Reply third = update(created, asking(using(report(3), 10, 2, TEN), 10));
    assertThat(granted(third)).isEqualTo(6_291_456);
    assertThat(group(third).at("/finalUnitIndication/finalUnitAction").asString())
        .isEqualTo("TERMINATE");
    assertThat(allowance(line)).isEqualTo("19922944 6291456 0");

    Reply released = release(created, using(report(4), 10, 3, 6_291_456));
    assertThat(released.status()).isEqualTo(204);
    assertThat(released.body()).isNull();
    assertThat(allowance(line)).isEqualTo("26214400 0 0");
    assertThat(sent("charge.recorded")).hasSize(3);
    assertThat(sessions(line)).containsExactly("RELEASED 4");
    everythingAddsUp();
  }

  @Test
  void theWalletPaysWhatTheAllowanceDoesNotCover() {
    UUID line = lineWith("0.00", 25, false, "5.00");

    Reply created = open(line);
    update(created, asking(using(report(2), 10, 1, 9_437_184), 10));
    Reply third = update(created, asking(using(report(3), 10, 2, TEN), 10));
    assertThat(granted(third)).isEqualTo(TEN);
    assertThat(group(third).has("finalUnitIndication")).isFalse();
    assertThat(allowance(line)).isEqualTo("19922944 6291456 0");
    assertThat(purse(line)).isEqualTo("5.000000 0.000000 0.049200");

    release(created, using(report(4), 10, 3, TEN));

    assertThat(purse(line)).isEqualTo("5.000000 0.049200 0.000000");
    List<JsonNode> charges = sent("charge.recorded");
    JsonNode last = charges.getLast();
    assertThat(charges).hasSize(3);
    assertThat(last.get("net").asString()).isEqualTo("0.041000");
    assertThat(last.get("tax").asString()).isEqualTo("0.008200");
    assertThat(last.get("gross").asString()).isEqualTo("0.049200");
    assertThat(last.get("units").asString()).startsWith("10485760");
    assertThat(last.get("allowanceUnits").asString()).startsWith("6291456");
    assertThat(last.get("moneyUnits").asString()).startsWith("4194304");
    everythingAddsUp();
  }

  @Test
  void twoSessionsNeverGetMoreThanThereIs() {
    UUID line = lineWith("0.00", 15, true, "0");

    Reply first = open(line);
    Reply second = open(line, 4712);
    Reply third =
        send(
            BASE,
            withId(asking(report(1), 10), 4713L).put("subscriberIdentifier", subscriber(line)));

    assertThat(granted(first)).isEqualTo(TEN);
    assertThat(granted(second)).isEqualTo(5_242_880);
    assertThat(third.status()).isEqualTo(403);
    assertThat(third.cause()).isEqualTo("QUOTA_LIMIT_REACHED");
    assertThat(sessions(line)).hasSize(2);
    everythingAddsUp();
  }

  @Test
  void whatIsNotUsedComesBackBeforeTheNextGrantIsWorkedOut() {
    UUID line = lineWith("0.00", 10, false, "0");
    Reply created = open(line);
    assertThat(allowance(line)).isEqualTo("0 10485760 0");

    Reply next = update(created, asking(using(report(2), 10, 1, MIB), 10));

    assertThat(granted(next)).isEqualTo(9 * MIB);
    assertThat(allowance(line)).isEqualTo("1048576 9437184 0");
  }

  @Test
  void aReleaseFreesEveryGroup() {
    UUID line = lineWith("0.00", 100, false, "5.00");
    Reply created =
        send(BASE, asking(asking(report(1), 10), 20).put("subscriberIdentifier", subscriber(line)));
    assertThat(created.status()).isEqualTo(201);
    update(created, asking(report(2), 10));
    assertThat(active(line)).isEqualTo(1);

    release(created, using(report(3), 10, 1, MIB));

    assertThat(active(line)).isZero();
    assertThat(allowance(line)).isEqualTo("1048576 0 103809024");
    everythingAddsUp();
  }

  @Test
  void moreThanWasGrantedIsBookedAsFarAsThereIsMoney() {
    UUID line = lineWith("0.00", 1, false, "0");
    Reply created = open(line);
    assertThat(granted(created)).isEqualTo(MIB);

    Reply next = update(created, asking(using(report(2), 10, 1, 2 * MIB), 10));

    assertThat(next.status()).isEqualTo(200);
    assertThat(group(next).get("resultCode").asString()).isEqualTo("QUOTA_LIMIT_REACHED");
    assertThat(group(next).has("grantedUnit")).isFalse();
    assertThat(allowance(line)).isEqualTo("1048576 0 0");
    assertThat(
            owner()
                .queryForList(
                    "select reason || ' ' || trunc(units) from unfunded_usage where tenant_id = ?",
                    String.class,
                    operator))
        .containsExactly("FUNDS 1048576");
    everythingAddsUp();
  }

  @Test
  void theSameReportIsBookedOnceAndAnsweredAlike() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    JsonNode report = asking(using(report(2), 10, 1, MIB), 10);

    Reply first = update(created, report);
    Reply again =
        update(
            created,
            ((tools.jackson.databind.node.ObjectNode) report.deepCopy())
                .put("retransmissionIndicator", true)
                .put("invocationTimeStamp", "2027-01-05T10:00:09Z"));
    Reply other = update(created, asking(using(report(2), 10, 1, 2 * MIB), 10));

    assertThat(again).isEqualTo(first);
    assertThat(other.status()).isEqualTo(400);
    assertThat(other.cause()).isEqualTo("CHARGING_FAILED");
    assertThat(allowance(line)).startsWith("1048576 ");
    assertThat(sent("charge.recorded")).hasSize(1);
  }

  @Test
  void anUnknownSessionIsOpenedUnderItsId() {
    UUID line = lineWith("0.00", 100, false, "0");
    UUID session = UUID.randomUUID();
    var report =
        asking(using(report(7), 10, 1, 5 * MIB), 10).put("subscriberIdentifier", subscriber(line));

    Reply reply = send(BASE + "/" + session + "/update", report);

    assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
    assertThat(granted(reply)).isEqualTo(TEN);
    assertThat(allowance(line)).isEqualTo("5242880 10485760 89128960");
    assertThat(sessions(line)).containsExactly("OPEN 7");
    assertThat(send(BASE + "/not-an-id/update", report).cause())
        .isEqualTo("RESOURCE_URI_STRUCTURE_NOT_FOUND");
  }

  @Test
  void usageWithoutALineIsKeptOnce() {
    UUID session = UUID.randomUUID();
    var report = using(report(2), 10, 1, MIB).put("subscriberIdentifier", "imsi-999700999999999");

    for (int time = 0; time < 2; time++) {
      Reply reply = send(BASE + "/" + session + "/update", report);
      assertThat(reply.status()).isEqualTo(404);
      assertThat(reply.cause()).isEqualTo("USER_UNKNOWN");
    }

    assertThat(
            owner()
                .queryForList(
                    "select reason || ' ' || trunc(units) from unfunded_usage where tenant_id = ?",
                    String.class,
                    operator))
        .containsExactly("NO_LINE 1048576");
  }

  @Test
  void afterItsEndASessionStillBooksButGetsNothing() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    release(created, report(2));

    Reply late = update(created, asking(using(report(3), 10, 1, MIB), 10));

    assertThat(late.status()).isEqualTo(200);
    assertThat(group(late).get("resultCode").asString()).isEqualTo("END_USER_SERVICE_DENIED");
    assertThat(allowance(line)).isEqualTo("1048576 0 103809024");
    assertThat(sessions(line)).containsExactly("RELEASED 3");
  }

  @Test
  void numbersMayJumpForwardButNotBack() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);

    assertThat(update(created, asking(using(report(5), 10, 1, MIB), 10)).status()).isEqualTo(200);
    Reply back = update(created, asking(using(report(3), 10, 2, MIB), 10));

    assertThat(back.status()).isEqualTo(400);
    assertThat(back.cause()).isEqualTo("CHARGING_FAILED");
    assertThat(allowance(line)).startsWith("1048576 ");
    assertThat(
            owner()
                .queryForObject(
                    "select anomalies::text from charging_session where tenant_id = ?",
                    String.class,
                    operator))
        .contains("SEQUENCE_GAP");
  }
}
