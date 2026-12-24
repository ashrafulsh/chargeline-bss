package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class CustomerIT extends CustomerTest {

  @Test
  void aNewCustomerHasAnAccountAndHidesWhatIsPrivate() {
    Answer mira = customer(mira());

    assertThat(mira.tag()).isEqualTo("\"1\"");
    assertThat(mira.body().get("name").asString()).isEqualTo("Mira Thorne");
    assertThat(mira.body().get("birthDate").asString()).isEqualTo("HIDDEN");
    assertThat(mira.body().get("document").asString()).isEqualTo("HIDDEN");
    assertThat(shown(mira)).containsExactly("m***@example.com", "***100", "***, Fieldport, DE");
    assertThat(mira.body().get("contacts").valueStream())
        .allMatch(contact -> contact.get("primary").asBoolean());

    JsonNode account = mira.body().get("accounts").get(0);
    assertThat(account.get("number").asString()).isEqualTo("TT-100001");
    assertThat(account.get("currency").asString()).isEqualTo("EUR");
    assertThat(account.get("zone").asString()).isEqualTo("Europe/Berlin");
    assertThat(account.get("creditLimit").asString()).isEqualTo("200.00");
    assertThat(account.get("paymentTermsDays").asInt()).isEqualTo(14);
    assertThat(account.get("risk").asString()).isEqualTo("LOW");
    assertThat(account.get("state").asString()).isEqualTo("OPEN");

    assertThat(customer(mira.id()).body()).isEqualTo(mira.body());
    assertThat(audited("customer.create")).isEqualTo(1);
    assertThat(audited("account.open")).isEqualTo(1);
  }

  @Test
  void aBusinessGetsItsOwnSeriesAndLongerTerms() {
    Answer company = customer(company("Brackwater Logistics GmbH"));

    Answer account =
        open(company.id(), changes("{\"kind\":\"POSTPAID\",\"cycleDay\":31,\"risk\":\"HIGH\"}"));

    assertThat(account.status()).isEqualTo(201);
    assertThat(account.body().get("number").asString()).isEqualTo("TT-200001");
    assertThat(account.body().get("paymentTermsDays").asInt()).isEqualTo(30);
    assertThat(account.body().get("segment").asString()).isEqualTo("BUSINESS");
    assertThat(account.body().get("risk").asString()).isEqualTo("HIGH");
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "/name | '   ' | name.missing",
        "/name | 'Mira\u202eThorne' | name.invalid",
        "/birthDate | 1899-12-31 | birth-date.invalid",
        "/birthDate | 2999-01-01 | birth-date.invalid",
        "/birthDate | 2015-01-01 | birth-date.too-young",
        "/documentNumber | '...' | document.invalid",
        "/contacts/0/value | mira.example.com | email.invalid",
        "/contacts/0/value | mira@example | email.invalid",
        "/contacts/1/value | 0999 555 0100 | phone.invalid",
        "/contacts/1/value | +999 555 0100 ext 5 | phone.invalid",
        "/contacts/2/address/city | ' ' | address.invalid",
        "/contacts/2/address/country | Germany | address.invalid",
        "/account/creditLimit | 200.001 | credit-limit.invalid",
        "/account/creditLimit | -1 | credit-limit.invalid",
      })
  void aValueThatIsNotPossibleIsNamed(String pointer, String value, String code) {
    ObjectNode body = mira();
    ObjectNode parent = (ObjectNode) body.at(pointer.substring(0, pointer.lastIndexOf('/')));
    parent.put(pointer.substring(pointer.lastIndexOf('/') + 1), value);

    Answer refused = agent(HttpMethod.POST, CUSTOMERS, null, body);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("customer.invalid");
    assertThat(refused.faults())
        .containsExactly(code + " " + pointer.replaceFirst("(/address)/.*", "$1"));
    assertThat(rows("customer")).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "32", "-1"})
  void aCycleDayIsADayOfAMonth(int day) {
    ObjectNode body = mira();
    ((ObjectNode) body.get("account")).put("cycleDay", day);

    assertThat(agent(HttpMethod.POST, CUSTOMERS, null, body).faults())
        .containsExactly("cycle-day.invalid /account/cycleDay");
  }

  @Test
  void aCycleDayIsAWholeNumber() {
    ObjectNode body = mira();
    ((ObjectNode) body.get("account")).put("cycleDay", 31.5);

    assertThat(agent(HttpMethod.POST, CUSTOMERS, null, body).status()).isEqualTo(400);
  }

  @Test
  void aPostpaidPersonNeedsABirthDate() {
    ObjectNode body = mira();
    body.remove("birthDate");
    assertThat(agent(HttpMethod.POST, CUSTOMERS, null, body).faults())
        .containsExactly("birth-date.needed /birthDate");

    Answer known = customer(person("Tobias Wren"));
    assertThat(open(known.id(), changes("{\"kind\":\"POSTPAID\",\"cycleDay\":1}")).faults())
        .containsExactly("birth-date.needed /birthDate");
    assertThat(open(known.id(), prepaid()).status()).isEqualTo(201);
  }

  @Test
  void theBirthDateOfAPostpaidPersonCannotBeTakenAway() {
    Answer mira = customer(mira());

    assertThat(changeCustomer(mira, "{\"remove\":[\"BIRTH_DATE\"]}").faults())
        .containsExactly("birth-date.needed /birthDate");
    assertThat(changeCustomer(mira, "{\"birthDate\":\"2015-01-01\"}").faults())
        .containsExactly("birth-date.too-young /birthDate");
    assertThat(changeCustomer(mira, "{\"remove\":[\"DOCUMENT\"]}").body().has("document"))
        .isFalse();
  }

  @Test
  void aPrepaidAccountHasNoCreditLimit() {
    Answer known = customer(person("Tobias Wren"));

    assertThat(open(known.id(), prepaid().put("creditLimit", "5.00")).faults())
        .containsExactly("credit-limit.prepaid /creditLimit");
    assertThat(open(known.id(), prepaid()).body().has("creditLimit")).isFalse();
  }

  @Test
  void aNameOf120EmojiIsKept() {
    String name = "🦊".repeat(120);

    assertThat(customer(person(name)).body().get("name").asString()).isEqualTo(name);
    assertThat(agent(HttpMethod.POST, CUSTOMERS, null, person(name + "🦊")).faults())
        .containsExactly("name.too-long /name");
  }

  @Test
  void whoLooksKnownIsShownBeforeASecondOneIsCreated() {
    Answer mira = customer(mira());
    ObjectNode again = person("Mira T.");
    again.putArray("contacts").add(contact("EMAIL", " mira@EXAMPLE.com "));

    Answer refused = agent(HttpMethod.POST, CUSTOMERS, null, again);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("customer.looks-known");
    assertThat(refused.body().get("matches"))
        .isEqualTo(
            JSON.readTree(
                """
                [{"id":"%s","name":"Mira Thorne","kind":"INDIVIDUAL","state":"ACTIVE","by":"EMAIL"}]
                """
                    .formatted(mira.id())));
    assertThat(refused.body().toString()).doesNotContainIgnoringCase("@example.com");

    Answer byDocument =
        agent(
            HttpMethod.POST,
            CUSTOMERS,
            null,
            person("Mira T.").put("documentNumber", "l01x 00-t47"));
    assertThat(byDocument.body().at("/matches/0/by").asString()).isEqualTo("DOCUMENT");

    customer(again.put("knownAnyway", true));
  }

  @Test
  void theLookupFindsTheExactAddressOfTheOwnOperatorOnly() {
    Answer mira = customer(mira());

    assertThat(lookup("MIRA@example.com ").body().at("/items/0/id").asString())
        .isEqualTo(mira.id());
    assertThat(lookup("mir@example.com").body().get("items")).isEmpty();
    operator = newOperator();
    assertThat(lookup("mira@example.com").body().get("items")).isEmpty();
  }

  @Test
  void theListIsByNameAndFindsTheBeginning() {
    List.of("mirabel Oake", "Mira Thorne", "Ann Mira", "Zed").forEach(this::prepaidPerson);

    assertThat(names("")).containsExactly("Ann Mira", "Mira Thorne", "mirabel Oake", "Zed");
    assertThat(names("?q=MIRA")).containsExactly("Mira Thorne", "mirabel Oake");
    assertThat(names("?q=%25")).isEmpty();
    assertThat(names("?q=tt-1")).containsExactly("mirabel Oake", "Mira Thorne", "Ann Mira", "Zed");
    assertThat(names("?q=TT-100003")).containsExactly("Ann Mira");

    Answer row = list("?q=TT-100003");
    assertThat(row.body().at("/items/0/account").asString()).isEqualTo("TT-100003");
    assertThat(row.body().at("/items/0/accounts").asInt()).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "&q=Per", "&q=TT-1"})
  void pagesMeetWithoutAGapAndWithoutANameInTheirMark(String filter) {
    IntStream.range(0, 7).forEach(number -> prepaidPerson("Person " + number));

    Answer first = list("?limit=3" + filter);
    Answer second = list("?limit=3" + filter + after(first));
    Answer third = list("?limit=3" + filter + after(second));

    assertThat(
            List.of(first, second, third).stream()
                .flatMap(page -> page.body().get("items").valueStream())
                .map(item -> item.get("name").asString()))
        .containsExactly(
            "Person 0", "Person 1", "Person 2", "Person 3", "Person 4", "Person 5", "Person 6");
    assertThat(third.body().has("next")).isFalse();
    assertThat(
            new String(
                java.util.Base64.getUrlDecoder().decode(first.body().get("next").asString()),
                java.nio.charset.StandardCharsets.ISO_8859_1))
        .doesNotContain("erson");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "?limit=100",
        "?limit=100&q=Per",
        "?limit=100&q=TT-1",
        "?limit=100&kind=INDIVIDUAL"
      })
  void aLongListCostsAsManyTripsAsAShortOne(String query) {
    prepaidPerson("Person 0");
    long one = trips.during(() -> list(query));
    IntStream.range(1, 50).forEach(number -> prepaidPerson("Person " + number));

    assertThat(trips.during(() -> assertThat(names(query)).hasSize(50)))
        .isEqualTo(one)
        .isLessThanOrEqualTo(3);
  }

  @Test
  void oneCustomerWithManyContactsAndAccountsCostsAsManyTripsAsASmallOne() {
    Answer company = customer(company("Brackwater"));
    long small = trips.during(() -> customer(company.id()));
    IntStream.range(0, 20)
        .forEach(
            number -> add(company, contact("EMAIL", "desk" + number + "@example.com"), "agent"));
    IntStream.range(0, 10).forEach(number -> open(company.id(), prepaid()));

    assertThat(
            trips.during(
                () ->
                    assertThat(customer(company.id()).body().get("contacts").size()).isEqualTo(20)))
        .isEqualTo(small)
        .isLessThanOrEqualTo(3);
    assertThat(add(company, contact("EMAIL", "one.more@example.com"), "agent").faults())
        .containsExactly("contacts.too-many /kind");
  }

  @Test
  void aChangeNeedsTheVersionThatWasRead() {
    Answer mira = customer(mira());
    String path = CUSTOMERS + "/" + mira.id();
    ObjectNode name = changes("{\"name\":\"Mira Thorne-Wren\"}");

    assertThat(agent(HttpMethod.PATCH, path, null, name).status()).isEqualTo(428);
    Answer changed = agent(HttpMethod.PATCH, path, mira.tag(), name);
    assertThat(changed.status()).isEqualTo(200);
    assertThat(changed.body().get("name").asString()).isEqualTo("Mira Thorne-Wren");
    assertThat(agent(HttpMethod.PATCH, path, mira.tag(), name).status()).isEqualTo(412);
  }

  @Test
  void aWrongValueIsNamedBeforeAnOldVersion() {
    Answer mira = customer(mira());
    ObjectNode blank = changes("{\"name\":\" \"}");
    ObjectNode terms = changes("{\"paymentTermsDays\":-1}");
    String account = ACCOUNTS + mira.body().get("accounts").get(0).get("id").asString();

    for (String old : new String[] {"\"99\"", "unusable"}) {
      Answer name = agent(HttpMethod.PATCH, CUSTOMERS + "/" + mira.id(), old, blank);
      assertThat(name.status()).isEqualTo(422);
      assertThat(agent(HttpMethod.PATCH, account, old, terms).status()).isEqualTo(422);
    }
  }

  @Test
  void aListCanHoldOrganisationsOnly() {
    prepaidPerson("Brack");
    Answer company = customer(company("Brackwater"));
    open(company.id(), prepaid());

    for (String query : new String[] {"", "&q=bra", "&q=TT-"}) {
      assertThat(names("?kind=ORGANISATION" + query)).containsExactly("Brackwater");
      assertThat(names("?kind=INDIVIDUAL" + query)).containsExactly("Brack");
    }
  }

  @Test
  void theContactsOfAClosedCustomerStayAsTheyAre() {
    Answer mira = customer(mira());
    add(mira, contact("EMAIL", "work@example.com"), "agent");
    Answer closed = closed(mira);
    String second = contactId(closed, "w***@example.com");
    String path = CUSTOMERS + "/" + mira.id() + "/contacts/" + second;

    for (Answer refused :
        List.of(
            add(mira, contact("EMAIL", "late@example.com"), "agent"),
            agent(HttpMethod.PUT, path + "/primary", null, null),
            agent(HttpMethod.DELETE, path, null, null))) {
      assertThat(refused.status()).isEqualTo(409);
      assertThat(refused.problem()).isEqualTo("customer.closed");
    }
    assertThat(customer(mira.id()).body().get("contacts")).isEqualTo(closed.body().get("contacts"));
  }

  @Test
  void anEmptySearchIsNoSearch() {
    assertThat(list("?q=").status()).isEqualTo(400);
  }

  @Test
  void contactsComeAndGoAndOneOfEachKindIsFirst() {
    Answer mira = customer(mira());
    Answer more = add(mira, contact("EMAIL", "work@example.com"), "agent");
    assertThat(more.status()).isEqualTo(201);
    assertThat(shown(more)).contains("m***@example.com", "w***@example.com");
    String first = contactId(more, "m***@example.com");
    String second = contactId(more, "w***@example.com");
    String path = CUSTOMERS + "/" + mira.id() + "/contacts/";

    Answer kept = agent(HttpMethod.DELETE, path + first, null, null);
    assertThat(kept.status()).isEqualTo(409);
    assertThat(kept.problem()).isEqualTo("contact.primary");

    Answer moved = agent(HttpMethod.PUT, path + second + "/primary", null, null);
    assertThat(moved.status()).isEqualTo(200);
    assertThat(
            moved
                .body()
                .get("contacts")
                .valueStream()
                .filter(contact -> contact.get("kind").asString().equals("EMAIL"))
                .filter(contact -> contact.get("primary").asBoolean())
                .map(contact -> contact.get("id").asString()))
        .containsExactly(second);
    assertThat(agent(HttpMethod.DELETE, path + first, null, null).status()).isEqualTo(204);
    assertThat(agent(HttpMethod.DELETE, path + second, null, null).status()).isEqualTo(204);
    assertThat(agent(HttpMethod.DELETE, path + second, null, null).status()).isEqualTo(404);
    assertThat(shown(customer(mira.id()))).containsExactly("***100", "***, Fieldport, DE");
  }

  @Test
  void aContactOfSomebodyElseCannotBeReachedThroughAnotherCustomer() {
    Answer mira = customer(mira());
    Answer other = customer(person("Tobias Wren"));
    String path = CUSTOMERS + "/" + other.id() + "/contacts/" + contactId(mira, "m***@example.com");

    assertThat(agent(HttpMethod.DELETE, path, null, null).status()).isEqualTo(404);
    assertThat(agent(HttpMethod.PUT, path + "/primary", null, null).status()).isEqualTo(404);
    assertThat(shown(customer(mira.id()))).hasSize(3);
  }

  @Test
  void aCustomerLoginSeesItselfAndChangesItsContactsOnly() {
    Answer mira = customer(mira());
    Answer other = customer(person("Tobias Wren"));
    String own = ownLogin(mira.id());
    String mine = CUSTOMERS + "/" + mira.id();
    String others = CUSTOMERS + "/" + other.id();
    String account = ACCOUNTS + mira.body().at("/accounts/0/id").asString();
    ObjectNode email = contact("EMAIL", "home@example.com");
    ObjectNode reveal = changes("{\"field\":\"BIRTH_DATE\",\"reason\":\"CUSTOMER_ASKED\"}");

    assertThat(callWith(own, HttpMethod.GET, mine, null, null).status()).isEqualTo(200);
    assertThat(callWith(own, HttpMethod.GET, account, null, null).status()).isEqualTo(200);
    assertThat(callWith(own, HttpMethod.POST, mine + "/contacts", null, email).status())
        .isEqualTo(201);
    assertThat(callWith(own, HttpMethod.POST, mine + "/reveal", null, reveal).status())
        .isEqualTo(200);

    assertThat(callWith(own, HttpMethod.GET, others, null, null).status()).isEqualTo(404);
    assertThat(callWith(own, HttpMethod.POST, others + "/contacts", null, email).status())
        .isEqualTo(404);
    assertThat(callWith(own, HttpMethod.POST, others + "/reveal", null, reveal).status())
        .isEqualTo(404);
    assertThat(callWith(ownLogin(other.id()), HttpMethod.GET, account, null, null).status())
        .isEqualTo(404);

    assertThat(callWith(own, HttpMethod.GET, CUSTOMERS, null, null).status()).isEqualTo(403);
    assertThat(callWith(own, HttpMethod.PATCH, mine, "\"1\"", changes("{\"name\":\"X\"}")).status())
        .isEqualTo(403);
    assertThat(callWith(own, HttpMethod.PATCH, account, "\"1\"", changes("{}")).status())
        .isEqualTo(403);
    assertThat(callWith(own, HttpMethod.POST, mine + "/accounts", null, prepaid()).status())
        .isEqualTo(403);
    assertThat(callWith(own, HttpMethod.POST, CUSTOMERS, null, mira()).status()).isEqualTo(403);
  }

  @Test
  void aCustomerLoginWithoutACustomerSeesNobody() {
    Answer mira = customer(mira());
    String nobody =
        LocalServices.identity()
            .token(Map.of("tenant_id", operator.toString(), "roles", List.of("customer")));

    assertThat(callWith(nobody, HttpMethod.GET, CUSTOMERS + "/" + mira.id(), null, null).status())
        .isEqualTo(404);
  }

  @Test
  void anotherOperatorFindsNothing() {
    Answer mira = customer(mira());
    String account = mira.body().at("/accounts/0/id").asString();

    operator = newOperator();

    assertThat(customer(mira.id()).status()).isEqualTo(404);
    assertThat(account(account).status()).isEqualTo(404);
    assertThat(names("")).isEmpty();
    assertThat(names("?q=TT-1")).isEmpty();
    assertThat(
            agent(HttpMethod.POST, CUSTOMERS, null, withParent(company("Sub"), mira.id())).faults())
        .containsExactly("parent.unknown /parentId");
  }

  private void prepaidPerson(String name) {
    ObjectNode body = person(name);
    body.set("account", prepaid());
    customer(body);
  }

  private Answer add(Answer customer, ObjectNode contact, String role) {
    return call(
        role, HttpMethod.POST, CUSTOMERS + "/" + customer.id() + "/contacts", null, contact);
  }

  private Answer lookup(String email) {
    return agent(HttpMethod.POST, LOOKUPS, null, JSON.createObjectNode().put("email", email));
  }

  private Answer list(String query) {
    return agent(HttpMethod.GET, CUSTOMERS + query, null, null);
  }

  private List<String> names(String query) {
    return list(query)
        .body()
        .get("items")
        .valueStream()
        .map(item -> item.get("name").asString())
        .toList();
  }

  private static String after(Answer page) {
    return "&after=" + UriUtils.encode(page.body().get("next").asString(), "UTF-8");
  }

  private static List<String> shown(Answer customer) {
    return customer
        .body()
        .get("contacts")
        .valueStream()
        .map(contact -> contact.get("shown").asString())
        .toList();
  }

  private static String contactId(Answer customer, String shown) {
    return customer
        .body()
        .get("contacts")
        .valueStream()
        .filter(contact -> contact.get("shown").asString().equals(shown))
        .findFirst()
        .orElseThrow()
        .get("id")
        .asString();
  }

  private long rows(String table) {
    return owner()
        .queryForObject(
            "select count(*) from " + table + " where tenant_id = ?",
            Long.class,
            UUID.fromString(operator.toString()));
  }
}
