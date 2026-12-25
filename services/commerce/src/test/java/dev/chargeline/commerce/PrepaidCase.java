package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.node.ObjectNode;

abstract class PrepaidCase extends DrivenCase {

  String pocket;
  String extra;

  @BeforeEach
  void miraPaysBefore() {
    account = open(mira.id(), prepaid()).id();
    pocket = offerWithAStartPrice("LK-PRE-10", "PREPAID", "9.99");
    extra = offerWithAStartPrice("LK-ADD-5G", "ADDON", "4.99", "LK-PRE-10");
  }

  Answer newPrepaidLine() {
    return ordered(newLineOf(pocket));
  }

  Answer moreDataFor(Answer line) {
    return ordered(change("ADD", line).put("offeringVersionId", extra));
  }

  void secondsLater(long seconds) {
    itIs(clock().instant().plusSeconds(seconds).toString());
  }

  void aRound() {
    work();
    driveAll();
  }

  String item(Answer order) {
    return readOrder(order).body().at("/items/0/id").asString();
  }

  static ObjectNode withAStartPrice(ObjectNode terms, String amount) {
    terms.set(
        "oneTimePrice",
        JSON.createObjectNode().put("amount", amount).put("taxCategory", "DEMO-STD"));
    return terms;
  }

  private String offerWithAStartPrice(String code, String kind, String amount, String... requires) {
    ObjectNode terms = withAStartPrice(terms("20.00"), amount);
    terms.set("requiresCodes", JSON.valueToTree(List.of(requires)));
    if (kind.equals("ADDON")) {
      terms.remove("monthlyPrice");
      terms.remove("speedProfile");
      terms.putArray("usagePrices");
      terms.putArray("allowances");
    }
    Answer saved = save(create(code, kind), terms);
    assertThat(saved.status()).as(String.valueOf(saved.body())).isEqualTo(200);
    Answer published = publish(saved);
    assertThat(published.status()).as(String.valueOf(published.body())).isEqualTo(200);
    return published.id();
  }
}
