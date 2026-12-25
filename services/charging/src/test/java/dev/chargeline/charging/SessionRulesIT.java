package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.TestCertificates;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class SessionRulesIT extends NetworkTest {

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  @Test
  void aSessionBelongsToTheClientThatOpenedIt() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    String other = register(operator, TestCertificates.CLIENT, true);

    Reply stolen =
        send(
            TestCertificates.CLIENT,
            networkToken(other),
            created.location() + "/release",
            using(report(2), 10, 1, MIB).toString());

    assertThat(stolen.status()).isEqualTo(404);
    assertThat(stolen.cause()).isEqualTo("RESOURCE_URI_STRUCTURE_NOT_FOUND");
    assertThat(sessions(line)).containsExactly("OPEN 1");
    assertThat(allowance(line)).startsWith("0 10485760 ");
  }

  @Test
  void theSameIdAtAnotherOperatorIsAnotherSession() {
    UUID mine = lineWith("0.00", 100, false, "0");
    Reply created = open(mine);
    UUID first = operator;
    aNewOperator();
    aNetworkFunction();
    UUID theirs = lineWith("0.00", 100, false, "0");

    Reply reply =
        send(
            created.location() + "/update",
            asking(using(report(2), 10, 1, MIB), 10)
                .put("subscriberIdentifier", subscriber(theirs)));

    assertThat(reply.status()).isEqualTo(200);
    assertThat(allowance(theirs)).startsWith("1048576 10485760 ");
    assertThat(allowance(mine)).startsWith("0 10485760 ");
    assertThat(sessions(mine)).containsExactly("OPEN 1");
    assertThat(first).isNotEqualTo(operator);
  }

  @Test
  void aNumberThatMovedStillPaysWithTheFirstAccount() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    String supi = subscriber(line);
    owner()
        .update(
            "update charged_subscription set state = 'TERMINATED', supi = supi where id = ?", line);
    UUID next = lineWith("0.00", 100, false, "0");
    owner().update("update charged_subscription set supi = ? where id = ?", supi, next);

    Reply released =
        release(created, using(report(2), 10, 1, MIB).put("subscriberIdentifier", supi));

    assertThat(released.status()).isEqualTo(204);
    assertThat(allowance(line)).startsWith("1048576 0 ");
    assertThat(allowance(next)).startsWith("0 0 ");
  }

  @Test
  void aSuspendedLineGetsNothingButItsUseIsBooked() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    owner().update("update charged_subscription set suspended = true where id = ?", line);

    Reply update = update(created, asking(using(report(2), 10, 1, MIB), 10));
    Reply again = update(created, asking(using(report(2), 10, 1, MIB), 10));
    Reply another = send(BASE, asking(report(1), 10).put("subscriberIdentifier", subscriber(line)));

    for (Reply reply : List.of(update, again, another)) {
      assertThat(reply.status()).isEqualTo(403);
      assertThat(reply.cause()).isEqualTo("END_USER_REQUEST_REJECTED");
    }
    assertThat(allowance(line)).startsWith("1048576 0 ");
    assertThat(sessions(line)).containsExactly("OPEN 2");
  }

  @Test
  void freeUseIsCountedAndCostsNothing() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = send(BASE, asking(report(1), 90).put("subscriberIdentifier", subscriber(line)));

    assertThat(created.status()).isEqualTo(201);
    assertThat(group(created).get("resultCode").asString())
        .isEqualTo("QUOTA_MANAGEMENT_NOT_APPLICABLE");
    assertThat(group(created).has("grantedUnit")).isFalse();
    release(created, using(report(2), 90, 1, 5 * MIB));

    JsonNode charge = sent("charge.recorded").getFirst();
    assertThat(charge.get("gross").asString()).isEqualTo("0");
    assertThat(charge.get("units").asString()).startsWith("5242880");
    assertThat(allowance(line)).isEqualTo("0 0 104857600");
  }

  @Test
  void aGroupWithoutAPriceIsKeptApart() {
    UUID line = lineWith("0.00", 100, false, "5.00");
    Reply created = open(line);

    Reply reply = update(created, asking(using(report(2), 50, 1, MIB), 50));

    assertThat(reply.status()).isEqualTo(200);
    assertThat(group(reply).get("resultCode").asString()).isEqualTo("RATING_FAILED");
    assertThat(unfunded()).containsExactly("NO_PRICE 1048576");
    everythingAddsUp();
  }

  @Test
  void aBillPaysWithoutTaxAndWithoutEnd() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    Reply created = open(line);
    assertThat(granted(created)).isEqualTo(100 * MIB);
    assertThat(group(created).has("finalUnitIndication")).isFalse();
    assertThat(created.body().at("/invocationResult/failureHandling").asString())
        .isEqualTo("CONTINUE");

    release(created, using(report(2), 10, 1, 2 * MIB));

    JsonNode charge = sent("charge.recorded").getFirst();
    assertThat(charge.get("net").asString()).isEqualTo("0.011000");
    assertThat(charge.get("tax").asString()).startsWith("0");
    assertThat(charge.get("gross").asString()).isEqualTo("0.011000");
    assertThat(
            owner()
                .queryForObject(
                    "select used || ' ' || reserved from bucket"
                        + " where account_id = ? and kind = 'CREDIT'",
                    String.class,
                    accountOf(line)))
        .isEqualTo("0.011000 0.000000");
    everythingAddsUp();
  }

  @Test
  void pastTheCreditLimitUseIsBilledAndNothingIsGranted() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    Reply created = open(line);
    owner()
        .update(
            "update bucket set used = 199.999 where account_id = ? and kind = 'CREDIT'",
            accountOf(line));

    Reply reply = update(created, asking(using(report(2), 10, 1, 2 * MIB), 10));

    assertThat(granted(reply)).as("the rest of the step that is paid").isEqualTo(77_824);
    assertThat(group(reply).at("/finalUnitIndication/finalUnitAction").asString())
        .isEqualTo("TERMINATE");
    assertThat(
            send(BASE, asking(report(1), 10).put("subscriberIdentifier", subscriber(line))).cause())
        .isEqualTo("QUOTA_LIMIT_REACHED");
    assertThat(sent("charge.recorded").getFirst().get("net").asString()).isEqualTo("0.011000");
    assertThat(unfunded()).isEmpty();
  }

  @Test
  void aReportThatContradictsItselfChangesNothing() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    ObjectNode twice = using(using(report(2), 10, 1, MIB), 10, 1, MIB);
    ObjectNode negative = using(report(2), 10, 1, -1);
    ObjectNode huge = using(report(2), 10, 1, (1L << 53) + 1);
    ObjectNode elsewhere = report(2).put("notifyUri", "https://elsewhere.example/");
    ObjectNode old = report(2).put("invocationTimeStamp", "2026-09-01T00:00:00Z");
    ObjectNode groups = report(2);
    for (int group = 1; group <= 21; group++) {
      asking(groups, group);
    }
    ObjectNode nobody = report(2);
    nobody.remove("nfConsumerIdentification");

    for (JsonNode wrong :
        List.of(
            twice,
            negative,
            huge,
            elsewhere,
            old,
            groups,
            nobody,
            report(-1),
            report(2).put("invocationSequenceNumber", 1L << 32))) {
      Reply reply = update(created, wrong);

      assertThat(reply.status()).as(wrong.toString()).isEqualTo(400);
      assertThat(reply.cause()).isEqualTo("CHARGING_FAILED");
    }
    assertThat(send(BASE, report(2).put("subscriberIdentifier", subscriber(line))).status())
        .isEqualTo(400);
    assertThat(sessions(line)).containsExactly("OPEN 1");
    assertThat(allowance(line)).startsWith("0 10485760 ");
  }

  @Test
  void withoutAChargingIdOnlyAClientWithoutFilesIsServed() {
    UUID line = lineWith("0.00", 100, false, "0");
    ObjectNode report = asking(report(1), 10).put("subscriberIdentifier", subscriber(line));
    report.remove("pDUSessionChargingInformation");

    assertThat(send(BASE, report).cause()).isEqualTo("CHARGING_FAILED");
    assertThat(sessions(line)).isEmpty();
    networkFunction = register(operator, TestCertificates.CLIENT, false);
    assertThat(send(BASE, report).status()).isEqualTo(201);
  }

  @Test
  void theTotalCountsWhenTheDirectionsSayOtherwise() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    ObjectNode report = using(report(2), 10, 1, MIB);
    ((ObjectNode) report.at("/multipleUnitUsage/0/usedUnitContainer/0")).put("uplinkVolume", 5);

    release(created, report);

    assertThat(allowance(line)).startsWith("1048576 0 ");
    assertThat(anomalies(line)).contains("TOTAL_DIFFERS");
  }

  @Test
  void theSameReportTenTimesAtOnceHasOneEffect() {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    List<Callable<Reply>> calls = new ArrayList<>();
    for (int call = 0; call < 10; call++) {
      ObjectNode report =
          asking(using(report(2), 10, 1, MIB), 10)
              .put("retransmissionIndicator", call > 0)
              .put("invocationTimeStamp", "2027-01-05T10:00:0" + call + "Z");
      calls.add(() -> answered(created, report));
    }

    assertThat(atTheSameTime(calls)).allMatch(reply -> reply.status() == 200).hasSize(10);

    assertThat(allowance(line)).startsWith("1048576 10485760 ");
    assertThat(sent("charge.recorded")).hasSize(1);
    everythingAddsUp();
  }

  @Test
  void anAccountThatIsBusyForTooLongAsksToComeBack() throws Exception {
    UUID line = lineWith("0.00", 100, false, "0");
    Reply created = open(line);
    try (Connection other =
        DriverManager.getConnection(
            dev.chargeline.platform.test.LocalServices.postgres().url("charging"),
            "postgres",
            dev.chargeline.platform.test.LocalServices.postgres().superuserPassword())) {
      other.setAutoCommit(false);
      try (var lock =
          other.prepareStatement("select 1 from charging_account where id = ? for update")) {
        lock.setObject(1, accountOf(line));
        lock.execute();
        Reply reply = update(created, using(report(2), 10, 1, MIB));
        assertThat(reply.status()).isEqualTo(429);
        assertThat(reply.cause()).isEqualTo("NF_SERVICE_CONGESTION_RISK");
      }
      other.rollback();
    }

    assertThat(update(created, using(report(2), 10, 1, MIB)).status()).isEqualTo(200);
  }

  private Reply answered(Reply created, ObjectNode report) {
    Reply reply = update(created, report);
    while (reply.status() == 429) {
      reply = update(created, report);
    }
    return reply;
  }
}
