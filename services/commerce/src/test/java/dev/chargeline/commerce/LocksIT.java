package dev.chargeline.commerce;

import static dev.chargeline.commerce.ParentCycleIT.together;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class LocksIT extends LineTest {

  private static final String ASKED = "{\"reason\":\"CUSTOMER\"}";

  @Test
  void changesAndSuspensionsOfManyLinesDoNotWaitForEachOther() throws InterruptedException {
    stock(20);
    List<Answer> lines =
        IntStream.range(0, 12)
            .mapToObj(
                place -> line(open(mira.id(), prepaid().put("kind", "POSTPAID")).id(), field20))
            .toList();
    List<Callable<Integer>> wishes = new ArrayList<>();
    for (int place = 0; place < lines.size(); place++) {
      Answer line = lines.get(place);
      wishes.add(
          place % 2 == 0
              ? () -> asked("agent", line, "suspend", ASKED).status()
              : () ->
                  asked(
                          "agent",
                          line,
                          "plan-change",
                          "{\"offeringVersionId\":\"%s\",\"when\":\"NOW\"}".formatted(field35))
                      .status());
    }

    assertThat(together(wishes)).containsOnly(202);
  }

  @Test
  void whoWaitsTooLongIsToldToTryAgain() {
    Answer line = line();

    Answer refused =
        inside(
            () -> {
              database
                  .sql("select id::text from billing_account where id = ?::uuid for update")
                  .param(account)
                  .query(String.class)
                  .single();
              return asked("agent", line, "terminate", "{}");
            });

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("changing-now");
    assertThat(state(read(line))).isEqualTo("ACTIVE");
  }
}
