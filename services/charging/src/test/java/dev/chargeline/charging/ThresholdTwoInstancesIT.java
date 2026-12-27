package dev.chargeline.charging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class ThresholdTwoInstancesIT extends CapScenes {

  @Test
  void sessionsThatPassAMarkTogetherTellItOnce() {
    UUID line = lineOf("POSTPAID", "0.00", 1024, true, "0");
    List<Reply> sessions =
        LongStream.range(0, 8).mapToObj(number -> open(line, 6_000 + number)).toList();

    atTheSameTime(
        sessions.stream().map(one -> (Callable<Reply>) () -> usesUp(one, 2, 103 * MIB)).toList());

    assertThat(marks()).containsExactly("0.8");

    atTheSameTime(
        sessions.stream().map(one -> (Callable<Reply>) () -> usesUp(one, 3, 40 * MIB)).toList());

    assertThat(marks()).containsExactly("0.8", "1");
    JsonNode last = sent("balance.threshold-crossed").getLast();
    assertThat(last.get("unit").asString()).isEqualTo("BYTE");
    assertThat(last.has("subscriptionId")).isFalse();
    assertThat(
            owner()
                .queryForList(
                    "select ratio::text from bucket_threshold where tenant_id = ? order by ratio",
                    String.class,
                    operator))
        .containsExactly("0.800", "1.000");
    everythingAddsUp();
  }

  @Test
  void aMarkThatIsWrittenTwiceIsToldOnce() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    UUID bucket =
        owner()
            .queryForObject(
                "select id from bucket where account_id = ? and kind = 'CAP'",
                UUID.class,
                accountOf(line));

    assertThat(crossed(bucket)).isEqualTo("{CAP_REACHED}");
    assertThat(crossed(bucket)).isEqualTo("{}");

    assertThat(
            owner()
                .queryForObject(
                    "select count(*) from outbox_event where tenant_id = ? and type = 'test.mark'",
                    Integer.class,
                    operator))
        .isEqualTo(1);
  }

  private String crossed(UUID bucket) {
    return inside(
        () ->
            database
                .sql(
                    """
                    select record_crossings(jsonb_build_array(jsonb_build_object(
                      'bucketId', cast(? as uuid), 'ratio', 1, 'kind', 'CAP_REACHED', 'at', now(),
                      'event', jsonb_build_object(
                        'id', gen_random_uuid(), 'destination', 'kafka',
                        'target', 'charging.balance.v1', 'key', 'mark', 'type', 'test.mark',
                        'version', 1, 'payload', '{}'::jsonb, 'at', now(),
                        'headers', '{}'::jsonb))))::text
                    """)
                .param(bucket)
                .query(String.class)
                .single());
  }

  @Test
  void theCreditLimitIsToldOnceAndTheRestIsBilled() {
    UUID line = lineOf("POSTPAID", "0.00", 1, false, "0");
    Reply session = open(line);

    uses(session, 2, MIB + 200_100 * 102_400L);
    Reply stopped = uses(session, 3, 102_400);

    assertThat(result(stopped)).isEqualTo("QUOTA_LIMIT_REACHED");
    assertThat(sent("balance.exhausted"))
        .singleElement()
        .satisfies(one -> assertThat(one.get("kind").asString()).isEqualTo("CREDIT"));
    assertThat(limit(line, "CREDIT")).isEqualTo("200.000000 200.101000 0.000000");
    assertThat(unfunded()).isEmpty();
  }

  private Reply uses(Reply session, int sequence, long bytes) {
    ObjectNode report = asking(using(report(sequence), 10, sequence, bytes), 10);
    return untilTaken(session.location() + "/update", report);
  }

  private Reply usesUp(Reply session, int sequence, long bytes) {
    return untilTaken(session.location() + "/update", using(report(sequence), 10, sequence, bytes));
  }

  private List<String> marks() {
    return sent("balance.threshold-crossed").stream()
        .map(one -> one.get("ratio").asString())
        .toList();
  }
}
