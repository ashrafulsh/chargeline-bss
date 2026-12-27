package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ObjectNode;

class TemplateIT extends NotificationCase {

  @Test
  void everyMessageHasAnEmailAndEveryUrgentOneAnSms() {
    Answer all = admin(HttpMethod.GET, TEMPLATES, null, null);

    assertThat(all.status()).isEqualTo(200);
    assertThat(
            all.body()
                .get("items")
                .valueStream()
                .map(one -> one.get("type").asString() + " " + one.get("channel").asString()))
        .containsExactly(
            "allowance-100 EMAIL",
            "allowance-80 EMAIL",
            "balance-exhausted EMAIL",
            "balance-exhausted SMS",
            "cap-100 EMAIL",
            "cap-100 SMS",
            "cap-80 EMAIL",
            "cap-80 SMS",
            "cap-extra EMAIL",
            "cap-extra SMS",
            "line-active EMAIL",
            "renewal-failed EMAIL");
    assertThat(all.body().get("types")).hasSize(8);
  }

  @Test
  void aNewTextIsANewVersionAndMessagesThatWaitKeepTheirs() {
    itIs("2027-01-20T22:30:00Z");
    String address = someEmail();
    String account = accountWith(email(address));
    hears(allowanceEvent(account));

    Answer changed =
        change(template("allowance-80", "EMAIL"), "New: {{allowance}}", "Hi {{customer}}");
    assertThat(changed.status()).as(String.valueOf(changed.body())).isEqualTo(200);
    assertThat(changed.tag()).isEqualTo("\"2\"");
    itIs("2027-01-21T11:00:00Z");
    hears(allowanceEvent(account));
    notifications.sendWhatIsDue();
    deliverAll();

    assertThat(TestMessages.to(address))
        .extracting("subject")
        .containsExactlyInAnyOrder("You have used 80% of your 10 GiB", "New: 10 GiB");
    assertThat(audited("notification-template.change")).isEqualTo(1);
  }

  @Test
  void twoPeopleCannotOverwriteEachOther() {
    Answer read = template("cap-80", "EMAIL");
    assertThat(change(read, "One", "One").status()).isEqualTo(200);

    assertThat(change(read, "Two", "Two").status()).isEqualTo(412);
  }

  @Test
  void twoPeopleWhoSaveAtTheSameMomentAreToldApart() throws Exception {
    try (ExecutorService people = Executors.newFixedThreadPool(2)) {
      for (int round = 0; round < 10; round++) {
        Answer read = template("cap-80", "EMAIL");
        Callable<Integer> save = () -> change(read, "One", "One").status();
        List<Integer> answers = new ArrayList<>();
        for (var answer : people.invokeAll(List.of(save, save))) {
          answers.add(answer.get());
        }
        assertThat(answers).containsExactlyInAnyOrder(200, 412);
      }
    }
  }

  @Test
  void aPlaceholderWithoutAValueIsRefusedWithItsName() {
    Answer refused = change(template("cap-80", "EMAIL"), "Hello", "Pay {{iban}} or {{7*7}}");

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("template.invalid");
    assertThat(refused.faults()).containsExactly("placeholder.unknown /body");
    assertThat(refused.body().at("/errors/0/detail").asString()).contains("{{iban}}");
  }

  @Test
  void aTextOfAHundredKilobytesIsRefused() {
    assertThat(change(template("cap-80", "EMAIL"), "Long", "x".repeat(100_000)).status())
        .isEqualTo(400);
    assertThat(change(template("cap-80", "SMS"), null, "x".repeat(481)).faults())
        .containsExactly("body.too-long /body");
  }

  @Test
  void aPreviewShowsSampleValuesAndSavesNothing() {
    Answer template = template("cap-80", "EMAIL");
    ObjectNode text =
        JSON.createObjectNode()
            .put("subject", "{{customer}}")
            .put("body", "<script>{{used}}</script>");

    Answer shown = admin(HttpMethod.POST, TEMPLATES + "/" + template.id() + "/preview", null, text);

    assertThat(shown.status()).as(String.valueOf(shown.body())).isEqualTo(200);
    assertThat(shown.body().get("subject").asString()).isEqualTo("Mira Thorne");
    assertThat(shown.body().get("body").asString()).isEqualTo("<script>40.00 EUR</script>");
    assertThat(template("cap-80", "EMAIL").body()).isEqualTo(template.body());
  }

  @Test
  void aTextForAnotherChannelCanBeAddedOnce() {
    ObjectNode sms =
        JSON.createObjectNode()
            .put("type", "allowance-80")
            .put("channel", "SMS")
            .put("body", "{{operator}}: 80% used");

    assertThat(admin(HttpMethod.POST, TEMPLATES, null, sms).status()).isEqualTo(201);
    Answer again = admin(HttpMethod.POST, TEMPLATES, null, sms);
    assertThat(again.status()).isEqualTo(409);
    assertThat(again.problem()).isEqualTo("template.exists");
    assertThat(admin(HttpMethod.POST, TEMPLATES, null, sms.put("type", "lottery")).status())
        .isEqualTo(422);
    assertThat(call("agent", HttpMethod.POST, TEMPLATES, null, sms).status()).isEqualTo(403);
  }
}
