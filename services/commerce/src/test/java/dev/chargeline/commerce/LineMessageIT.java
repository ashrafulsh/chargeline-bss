package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LineMessageIT extends DrivenCase {

  @Test
  void aNewLineIsWelcomedOnceAndNothingIsSaidAboutAPlanChange() {
    Answer order = ordered(newLineOf(field20));
    settle();
    Answer line = lineOf(order);
    ordered(planChange(line, field35));
    settle();

    assertThat(rows("select type || ' ' || (params ->> 'offer') from notification"))
        .containsExactly("line-active Field 20");
  }
}
