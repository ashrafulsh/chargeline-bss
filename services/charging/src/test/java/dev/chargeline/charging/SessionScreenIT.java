package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class SessionScreenIT extends NetworkTest {

  private static final String LIST = API + "/sessions?accountId=";
  private static final Instant START = Instant.parse("2027-01-05T10:00:00Z");

  private UUID line;
  private String agent;

  @BeforeEach
  void aLineWithLittleData() {
    itIs(START.toString());
    line = lineWith("0.00", 25, false, "5.00");
    agent = person("nadia.agent", "agent");
  }

  @Test
  void aPersonSeesWhatASessionUsedAndWhatItCost() {
    Reply created = open(line);
    update(created, asking(using(report(2), 10, 1, 9 * MIB), 10));
    update(created, asking(using(report(3), 10, 2, 10 * MIB), 10));

    JsonNode open = only(get(agent, LIST + accountOf(line)));
    assertThat(open.get("state").asString()).isEqualTo("OPEN");
    assertThat(open.get("line").asString()).startsWith("+999");
    assertThat(open.get("currency").asString()).isEqualTo("EUR");
    assertThat(open.get("chargingId").asString()).isEqualTo("4711");
    assertThat(open.has("closedAt")).isFalse();
    assertThat(usage(open)).containsExactly("10 BYTE 19922944 0.000000");

    release(created, using(report(4), 10, 3, 10 * MIB));

    JsonNode closed = only(get(agent, LIST + accountOf(line)));
    assertThat(closed.get("state").asString()).isEqualTo("RELEASED");
    assertThat(closed.get("closedAt").asString()).isEqualTo(START.toString());
    assertThat(usage(closed)).containsExactly("10 BYTE 30408704 0.049200");
  }

  @Test
  void aSessionShowsItsCallsWithTheirGrants() {
    Reply created = open(line);
    update(created, asking(using(report(2), 10, 1, 9 * MIB), 10));
    release(created, using(report(5), 10, 2, MIB));

    Answer seen = get(agent, session(created));

    assertThat(seen.status()).isEqualTo(200);
    assertThat(seen.body().at("/session/anomalies/0").asString()).isEqualTo("SEQUENCE_GAP");
    List<String> calls = new ArrayList<>();
    for (JsonNode call : seen.body().get("calls")) {
      calls.add(
          call.get("sequence").asInt()
              + " "
              + call.get("kind").asString()
              + " "
              + call.get("status").asInt()
              + grants(call));
    }
    assertThat(calls)
        .containsExactly(
            "5 RELEASE 204",
            "2 UPDATE 200 10 BYTE SUCCESS 10485760 false",
            "1 CREATE 201 10 BYTE SUCCESS 10485760 false");
  }

  @Test
  void aMessageIsShownLikeASession() {
    send(BASE, message(line, 4712L, START, START));

    JsonNode sent = only(get(agent, LIST + accountOf(line)));

    assertThat(sent.get("state").asString()).isEqualTo("RELEASED");
    assertThat(usage(sent)).containsExactly("40 MESSAGE 1 0.060000");
  }

  @Test
  void theListComesInPagesTheNewestFirstAndCanShowTheOpenOnesOnly() {
    List<String> opened = new ArrayList<>();
    for (int number = 0; number < 5; number++) {
      itIs(START.plusSeconds(number / 2).toString());
      opened.addFirst(idOf(open(line, 100 + number)));
    }
    release(new Reply(201, BASE + "/" + opened.get(2), null), report(2));

    List<String> seen = new ArrayList<>();
    String next = "";
    do {
      Answer page = get(agent, LIST + accountOf(line) + "&limit=2" + next);
      page.body().get("items").forEach(item -> seen.add(item.get("id").asString()));
      next = page.body().has("next") ? "&after=" + page.text("next") : null;
    } while (next != null);

    assertThat(seen).containsExactlyInAnyOrderElementsOf(opened);
    assertThat(seen.getFirst()).isEqualTo(opened.getFirst());
    assertThat(seen.getLast()).isIn(opened.subList(3, 5));
    assertThat(get(agent, LIST + accountOf(line) + "&state=OPEN").body().get("items")).hasSize(4);
    assertThat(get(agent, LIST + accountOf(line) + "&state=RELEASED").body().get("items"))
        .hasSize(1);
  }

  @Test
  void aCustomerSeesTheirOwnSessionsOnly() {
    UUID stranger = lineWith("0.00", 25, false, "5.00");
    Reply own = open(line);
    Reply other = open(stranger);
    String mira = customerOf(accountOf(line));

    assertThat(get(mira, LIST + accountOf(line)).status()).isEqualTo(200);
    assertThat(get(mira, session(own)).status()).isEqualTo(200);
    assertThat(get(mira, LIST + accountOf(stranger)).problem()).isEqualTo("account.unknown");
    assertThat(get(mira, session(other)).problem()).isEqualTo("session.unknown");
    assertThat(get(mira, API + "/sessions/" + UUID.randomUUID()).problem())
        .isEqualTo("session.unknown");
    assertThat(get(person("shop", "partner-api"), session(own)).status()).isEqualTo(403);
  }

  @Test
  void aPersonOfAnotherOperatorSeesNothing() {
    Reply own = open(line);
    UUID account = accountOf(line);
    aNewOperator();
    String sam = person("sam.agent", "agent");

    assertThat(get(sam, LIST + account).problem()).isEqualTo("account.unknown");
    assertThat(get(sam, session(own)).problem()).isEqualTo("session.unknown");
  }

  @Test
  void aNetworkFunctionCannotReadTheScreen() {
    assertThat(get(networkToken(networkFunction), LIST + accountOf(line)).status()).isEqualTo(401);
  }

  @Test
  void thirtySessionsCostAsManyQueriesAsOne() {
    UUID many = lineWith("0.00", 1000, false, "5.00");
    open(line);
    for (int number = 0; number < 30; number++) {
      update(open(many, number), using(report(2), 10, 1, MIB));
    }

    int forOne = trips.during(() -> get(agent, LIST + accountOf(line) + "&limit=100"));
    int forThirty =
        trips.during(
            () ->
                assertThat(get(agent, LIST + accountOf(many) + "&limit=100").body().get("items"))
                    .hasSize(30));

    assertThat(forThirty)
        .as(String.join("\n", trips.seen()))
        .isEqualTo(forOne)
        .isLessThanOrEqualTo(3);
  }

  private static String session(Reply created) {
    return API + "/sessions/" + idOf(created);
  }

  private static String idOf(Reply created) {
    return created.location().substring(created.location().lastIndexOf('/') + 1);
  }

  private static JsonNode only(Answer list) {
    assertThat(list.status()).as(String.valueOf(list.body())).isEqualTo(200);
    assertThat(list.body().get("items")).hasSize(1);
    return list.body().at("/items/0");
  }

  private static List<String> usage(JsonNode session) {
    return StreamSupport.stream(session.get("usage").spliterator(), false)
        .map(
            one ->
                one.get("ratingGroup").asInt()
                    + " "
                    + one.get("unit").asString()
                    + " "
                    + one.get("used").asLong()
                    + " "
                    + one.get("cost").asString())
        .toList();
  }

  private static String grants(JsonNode call) {
    StringBuilder text = new StringBuilder();
    for (JsonNode grant : call.get("grants")) {
      text.append(' ')
          .append(grant.get("ratingGroup").asInt())
          .append(' ')
          .append(grant.get("unit").asString())
          .append(' ')
          .append(grant.get("result").asString())
          .append(' ')
          .append(grant.get("granted").asLong())
          .append(' ')
          .append(grant.get("last").asBoolean());
    }
    return text.toString();
  }
}
