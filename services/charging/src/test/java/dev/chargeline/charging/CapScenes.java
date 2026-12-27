package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

abstract class CapScenes extends NetworkTest {

  static final long CENT = 512_000;
  static final String WORDS = "roaming-cap-1";

  @BeforeEach
  void january() {
    itIs("2027-01-05T10:00:00Z");
  }

  Reply roaming(UUID line, long chargingId) {
    return send(
        BASE,
        withId(asking(report(1), 20), chargingId)
            .put("subscriberIdentifier", subscriber(line))
            .put("notifyUri", "https://127.0.0.1:1/" + chargingId));
  }

  Reply roams(Reply session, int sequence, long bytes) {
    return update(session, asking(using(report(sequence), 20, sequence, bytes), 20));
  }

  static String result(Reply reply) {
    return group(reply).get("resultCode").asString();
  }

  static String limit(UUID line, String kind) {
    return owner()
        .queryForObject(
            "select granted || ' ' || used || ' ' || reserved from bucket"
                + " where account_id = ? and kind = ? order by valid_from limit 1",
            String.class,
            accountOf(line),
            kind);
  }

  static void withoutCaps(UUID line) {
    UUID account = accountOf(line);
    owner()
        .update(
            "delete from balance_entry where bucket_id in"
                + " (select id from bucket where account_id = ? and kind = 'CAP')",
            account);
    owner().update("delete from bucket where account_id = ? and kind = 'CAP'", account);
  }

  Answer lift(String token, UUID line) {
    return post(
        token,
        API + "/accounts/" + accountOf(line) + "/caps/ROAMING/lift",
        Map.of("textVersion", WORDS));
  }

  JsonNode cap(UUID line) {
    Answer answer = get(person("nora", "agent"), API + "/accounts/" + accountOf(line) + "/caps");
    assertThat(answer.status()).as(String.valueOf(answer.body())).isEqualTo(200);
    assertThat(answer.body().get("caps")).hasSize(1);
    return answer.body().at("/caps/0");
  }

  List<String> told() {
    return sent("cap.threshold-crossed").stream()
        .map(one -> one.get("kind").asString() + " " + one.get("used").asString())
        .toList();
  }
}
