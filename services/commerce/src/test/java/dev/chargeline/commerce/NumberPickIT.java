package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class NumberPickIT extends LineTest {

  @BeforeEach
  void fiftyNumbers() {
    assertThat(importing(NUMBERS, numbers(50)).body().get("added").asInt()).isEqualTo(45);
  }

  @Test
  void twoHundredPeopleShareFiftyNumbersWithoutADuplicate() throws InterruptedException {
    Callable<Answer> pick = () -> reserve("{\"count\":1}");

    List<Answer> answers = ParentCycleIT.together(Collections.nCopies(200, pick));

    assertThat(answers.stream().filter(answer -> answer.status() == 201))
        .hasSize(50)
        .extracting(answer -> answer.body().at("/numbers/0/number").asString())
        .doesNotHaveDuplicates();
    assertThat(answers.stream().filter(answer -> answer.status() == 409))
        .hasSize(150)
        .allMatch(answer -> answer.problem().equals("number.not-available"));
  }

  @Test
  void oneNumberAskedForByNameGoesToOnePerson() throws InterruptedException {
    String wish = "{\"number\":\"+9995500007\"}";
    String other = otherAgent();

    assertThat(
            ParentCycleIT.together(
                List.<Callable<Integer>>of(
                    () -> reserve(wish).status(),
                    () ->
                        callWith(other, HttpMethod.POST, NUMBERS + "/reservations", null, wish)
                            .status())))
        .containsExactlyInAnyOrder(201, 409);
  }

  @Test
  void aHoldEndsAfterThirtyMinutesEvenWhenNobodyTidiedUp() {
    Answer held = reserve("{\"count\":10}");
    assertThat(held.body().get("until").asString()).isEqualTo("2027-01-10T09:30:00Z");
    assertThat(reserve("{\"count\":10}").body().get("numbers")).hasSize(10);
    for (int time = 0; time < 3; time++) {
      reserve("{\"count\":10}");
    }
    assertThat(reserve("{\"count\":1}").status()).isEqualTo(409);

    itIs("2027-01-10T09:30:00Z");

    String late = held.body().at("/numbers/9/id").asString();
    String wish = "{\"number\":\"" + held.body().at("/numbers/9/number").asString() + "\"}";
    assertThat(
            callWith(otherAgent(), HttpMethod.POST, NUMBERS + "/reservations", null, wish).status())
        .isEqualTo(201);
    assertThat(newLine(account, field20, late, freeCard()).faults())
        .containsExactly("number.not-available /items/0/numberId");
    assertThat(
            callWith(
                    otherAgent(),
                    HttpMethod.POST,
                    NUMBERS + "/reservations",
                    null,
                    "{\"count\":10}")
                .body()
                .get("numbers"))
        .hasSize(10);
  }
}
