package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class CatalogIT extends CatalogTest {

  @Test
  void aNewOfferIsADraftThatSaysWhatIsMissing() {
    Answer draft = create("LK-POST-20");

    assertThat(draft.status()).isEqualTo(201);
    assertThat(draft.tag()).isEqualTo("\"1\"");
    assertThat(draft.body().get("state").asString()).isEqualTo("DRAFT");
    assertThat(draft.body().get("currency").asString()).isEqualTo("EUR");
    assertThat(draft.faults())
        .containsExactly("speed-profile.missing /speedProfile", "price.missing /monthlyPrice");
    assertThat(create("LK-POST-20").problem()).isEqualTo("offering.code-taken");
    assertThat(create("LK-POST-20").status()).isEqualTo(409);
  }

  @ParameterizedTest
  @CsvSource({
    "lk-post-20",
    "LK POST 20",
    "-LK",
    "LK--20",
    "''",
    "ABCDEFGHIJKLMNOPQRSTUVWXYZ-12345"
  })
  void aCodeHasOneSpelling(String code) {
    Answer refused = create(code);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("offering.invalid");
    assertThat(refused.faults()).containsExactly("code.invalid /code");
  }

  @Test
  void savedTermsComeBackAsTheyWereWritten() {
    ObjectNode terms = terms("20.00");
    terms.put("sellableFrom", "2099-01-01T00:00:00Z");
    Answer saved = save(create("LK-POST-20"), terms);

    assertThat(saved.status()).isEqualTo(200);
    assertThat(saved.tag()).isEqualTo("\"2\"");
    assertThat(saved.body().get("terms")).isEqualTo(terms);
    assertThat(saved.body().get("monthlyPrice"))
        .isEqualTo(JSON.readTree("{\"net\":\"20.00\",\"gross\":\"24.00\"}"));
    assertThat(read(VERSIONS + saved.id()).body()).isEqualTo(saved.body());
  }

  @ParameterizedTest
  @CsvSource({
    "-1,price.negative /monthlyPrice/amount",
    "1e10,price.invalid /monthlyPrice/amount",
    "10000000000,price.too-large /monthlyPrice/amount",
    "0.0000001,price.scale /monthlyPrice/amount",
    "'20,00',price.invalid /monthlyPrice/amount",
    "'',price.invalid /monthlyPrice/amount"
  })
  void aPriceThatCannotBeStoredIsRefusedWithItsPlace(String amount, String fault) {
    Answer draft = create("LK-POST-20");

    Answer refused = save(draft, terms(amount));

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.faults()).containsExactly(fault);
    assertThat(read(VERSIONS + draft.id()).tag()).isEqualTo(draft.tag());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/name",
        "/description",
        "/channels",
        "/segments",
        "/requiresCodes",
        "/usagePrices",
        "/allowances",
        "/monthlyPrice/amount",
        "/monthlyPrice/taxCategory",
        "/usagePrices/0/ratingGroup",
        "/usagePrices/0/amount",
        "/usagePrices/0/stepUnits",
        "/usagePrices/0/minimumUnits",
        "/usagePrices/0/taxCategory",
        "/allowances/0/ratingGroups",
        "/allowances/0/amount",
        "/allowances/0/shareable",
        "/allowances/0/stopWhenEmpty"
      })
  void aMissingValueIsNotUnderstood(String pointer) {
    Answer draft = create("LK-POST-20");
    JsonPointer place = JsonPointer.compile(pointer);
    String name = place.last().getMatchingProperty();
    ObjectNode without = terms("20.00");
    ((ObjectNode) without.at(place.head())).remove(name);
    ObjectNode empty = terms("20.00");
    ((ObjectNode) empty.at(place.head())).putNull(name);

    assertThat(save(draft, without).status()).isEqualTo(400);
    assertThat(save(draft, empty).status()).isEqualTo(400);
    assertThat(read(VERSIONS + draft.id()).tag()).isEqualTo(draft.tag());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/channels",
        "/segments",
        "/requiresCodes",
        "/usagePrices",
        "/allowances",
        "/allowances/0/ratingGroups"
      })
  void aHoleInAListIsNotUnderstood(String pointer) {
    Answer draft = create("LK-POST-20");
    ObjectNode terms = terms("20.00");
    ((ArrayNode) terms.at(pointer)).addNull();

    assertThat(save(draft, terms).status()).isEqualTo(400);
  }

  @Test
  void aDraftWithFaultsIsNotPublished() {
    ObjectNode terms = terms("20.005");
    ((ObjectNode) terms.get("usagePrices").get(1)).put("ratingGroup", 40);
    terms.put("sellableFrom", "2020-01-01T00:00:00Z");
    Answer saved = save(create("LK-POST-20"), terms);

    Answer refused = publish(saved);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.faults())
        .containsExactly(
            "price.digits /monthlyPrice/amount",
            "sellable-from.past /sellableFrom",
            "allowance.unpriced /allowances/1")
        .isEqualTo(saved.faults());
    assertThat(read(VERSIONS + saved.id()).body().get("state").asString()).isEqualTo("DRAFT");
  }

  @Test
  void aZeroPriceIsAllowedAndFree() {
    assertThat(published("LK-POST-20", terms("0")).body().get("monthlyPrice"))
        .isEqualTo(JSON.readTree("{\"net\":\"0.00\",\"gross\":\"0.00\"}"));
  }

  @Test
  void theNextVersionEndsTheSaleOfTheOneBefore() {
    Answer first = published("LK-POST-20", terms("20.00"));
    Answer draft = nextDraft(first);
    assertThat(draft.status()).isEqualTo(201);
    assertThat(draft.body().get("number").asInt()).isEqualTo(2);
    assertThat(draft.body().get("terms")).isEqualTo(terms("20.00"));
    assertThat(nextDraft(first).problem()).isEqualTo("draft-exists");

    Answer second = publish(save(draft, terms("21.00")));

    assertThat(second.status()).isEqualTo(200);
    assertThat(second.body().get("publishedBy").asString()).isEqualTo("test.person");
    JsonNode old = read(VERSIONS + first.id()).body();
    assertThat(old.get("sellableTo")).isEqualTo(second.body().get("terms").get("sellableFrom"));
    assertThat(old.get("sale").asString()).isEqualTo("ENDED");
    assertThat(second.body().get("sale").asString()).isEqualTo("ON_SALE");
    assertThat(read(SELLABLE).body().get("items").get(0).get("monthlyPrice").get("net").asString())
        .isEqualTo("21.00");
    JsonNode versions = read(OFFERINGS + "/" + first.body().get("offeringId").asString()).body();
    assertThat(versions.get("versions").valueStream().map(version -> version.get("number").asInt()))
        .containsExactly(2, 1);
  }

  @Test
  void ofTwoWhoPublishTheSameDraftOneIsToldItIsPublished() {
    Answer draft = save(create("LK-POST-20"), terms("20.00"));

    List<Answer> answers;
    try (ExecutorService people = Executors.newFixedThreadPool(2)) {
      answers =
          IntStream.range(0, 2)
              .mapToObj(person -> CompletableFuture.supplyAsync(() -> publish(draft), people))
              .toList()
              .stream()
              .map(CompletableFuture::join)
              .toList();
    }

    assertThat(answers).extracting(Answer::status).containsExactlyInAnyOrder(200, 409);
    assertThat(answers)
        .filteredOn(answer -> answer.status() == 409)
        .extracting(Answer::problem)
        .containsExactly("version-frozen");
    assertThat(events(draft.id())).isEqualTo(1);
  }

  @Test
  void aChangeNeedsTheVersionThatWasRead() {
    Answer draft = create("LK-POST-20");
    save(draft, terms("20.00"));

    assertThat(save(draft, terms("21.00")).status()).isEqualTo(412);
    assertThat(publish(draft).status()).isEqualTo(412);
    assertThat(
            call("catalog-manager", HttpMethod.PUT, VERSIONS + draft.id(), null, terms("1"))
                .status())
        .isEqualTo(428);
  }

  @Test
  void aPublishedVersionIsNeitherSavedNorDeletedAndIsRetiredOnce() {
    Answer version = published("LK-POST-20", terms("20.00"));

    assertThat(save(version, terms("21.00")).problem()).isEqualTo("version-frozen");
    assertThat(delete(version).problem()).isEqualTo("version-frozen");
    Answer retired = retire(version);
    assertThat(retired.status()).isEqualTo(200);
    assertThat(retired.body().get("state").asString()).isEqualTo("RETIRED");
    assertThat(retired.body().get("terms")).isEqualTo(version.body().get("terms"));
    assertThat(retire(version).problem()).isEqualTo("offering.not-published");
    assertThat(read(SELLABLE).codes()).isEmpty();
  }

  @Test
  void theOnlyDraftOfAnOfferTakesTheOfferWithIt() {
    Answer first = create("LK-POST-20");
    assertThat(delete(first).status()).isEqualTo(204);
    assertThat(read(VERSIONS + first.id()).status()).isEqualTo(404);
    assertThat(read(OFFERINGS).codes()).isEmpty();

    Answer draft = nextDraft(published("LK-POST-20", terms("20.00")));
    assertThat(delete(draft).status()).isEqualTo(204);
    assertThat(read(OFFERINGS).codes()).containsExactly("LK-POST-20");
  }

  @Test
  void theOffersOfAnotherOperatorAreNotThere() {
    Answer version = published("LK-POST-20", terms("20.00"));
    String offering = OFFERINGS + "/" + version.body().get("offeringId").asString();
    String path = VERSIONS + version.id();

    assertThat(
            List.of(
                stranger(HttpMethod.GET, offering, null),
                stranger(HttpMethod.POST, offering + "/versions", null),
                stranger(HttpMethod.GET, path, null),
                stranger(HttpMethod.PUT, path, terms("1.00")),
                stranger(HttpMethod.DELETE, path, null),
                stranger(HttpMethod.POST, path + "/publish", null),
                stranger(HttpMethod.POST, path + "/retire", null)))
        .allSatisfy(
            answer -> {
              assertThat(answer.status()).isEqualTo(404);
              assertThat(answer.problem()).isEqualTo("offering.unknown");
            });
    assertThat(stranger(HttpMethod.GET, SELLABLE + "?limit=100", null).body().toString())
        .doesNotContain(version.id());
  }

  @Test
  void whoMayOnlyReadCannotChangeAnything() {
    Answer version = published("LK-POST-20", terms("20.00"));

    assertThat(call("agent", HttpMethod.GET, VERSIONS + version.id(), null, null).status())
        .isEqualTo(200);
    Answer refused =
        call("agent", HttpMethod.PUT, VERSIONS + version.id(), version.tag(), terms("1.00"));
    assertThat(refused.status()).isEqualTo(403);
    assertThat(refused.body().get("permission").asString()).isEqualTo("catalog.write");
    assertThat(call("customer", HttpMethod.GET, OFFERINGS, null, null).status()).isEqualTo(403);
  }

  @Test
  void theListShowsTheVersionThatCountsAndFiltersByState() {
    Answer onSale = published("A-ON-SALE", terms("20.00"));
    save(nextDraft(onSale), terms("25.00"));
    create("B-DRAFT");
    retire(published("C-RETIRED", terms("20.00")));

    JsonNode all = read(OFFERINGS).body().get("items");
    assertThat(all.valueStream().map(offer -> offer.get("code").asString()))
        .containsExactly("A-ON-SALE", "B-DRAFT", "C-RETIRED");
    assertThat(all.get(0).get("monthlyPrice").asString()).isEqualTo("20.00");
    assertThat(all.get(0).get("sale").asString()).isEqualTo("ON_SALE");
    assertThat(all.valueStream().map(offer -> offer.get("draftWaiting").asBoolean()))
        .containsExactly(true, false, false);
    assertThat(read(OFFERINGS + "?state=PUBLISHED").codes()).containsExactly("A-ON-SALE");
    assertThat(read(OFFERINGS + "?state=DRAFT").codes()).containsExactly("A-ON-SALE", "B-DRAFT");
    assertThat(read(OFFERINGS + "?state=RETIRED").codes()).containsExactly("C-RETIRED");
  }

  @Test
  void bothListsArePagedByCode() {
    published("LK-A", terms("1.00"));
    published("LK-B", terms("1.00"));
    published("LK-C", terms("1.00"));

    assertThat(List.of(OFFERINGS, SELLABLE))
        .allSatisfy(
            list -> {
              Answer first = read(list + "?limit=2");
              assertThat(first.codes()).containsExactly("LK-A", "LK-B");
              Answer second = read(list + "?limit=2&after=" + first.body().get("next").asString());
              assertThat(second.codes()).containsExactly("LK-C");
              assertThat(second.body().has("next")).isFalse();
            });
  }

  @Test
  void fiftyOffersNeedNoMoreRoundTripsThanOne() {
    Answer one = published("LK-00", terms("1.00"));
    String offering = OFFERINGS + "/" + one.body().get("offeringId").asString();
    List<String> lists = List.of(OFFERINGS + "?limit=100", SELLABLE + "?limit=100", offering);
    List<Integer> before = lists.stream().map(this::tripsOf).toList();

    copies(49);

    assertThat(read(OFFERINGS + "?limit=100").codes()).hasSize(50);
    assertThat(read(SELLABLE + "?limit=100").codes()).hasSize(50);
    assertThat(lists.stream().map(this::tripsOf).toList()).isEqualTo(before);
    assertThat(before).allSatisfy(count -> assertThat(count).isLessThanOrEqualTo(3));
    assertThat(tripsOf(VERSIONS + one.id())).isLessThanOrEqualTo(3);
  }

  @Test
  void aChangeStandsInTheAuditTrailWithItsOldAndNewPrice() {
    Answer first = save(create("LK-POST-20"), terms("20.00"));
    publish(save(first, terms("21.00")));

    assertThat(
            inside(
                () ->
                    database
                        .sql(
                            """
                            select action || ' ' || coalesce(before #>> '{monthlyPrice,amount}', '-')
                                   || ' ' || coalesce(after #>> '{monthlyPrice,amount}', '-')
                              from audit_entry where subject_id = 'LK-POST-20' order by seq limit 10
                            """)
                        .query(String.class)
                        .list()))
        .containsExactly(
            "offering.create - -",
            "offering.save - 20",
            "offering.save 20 21",
            "offering.publish - -");
  }

  private int tripsOf(String path) {
    return trips.during(() -> assertThat(read(path).status()).isEqualTo(200));
  }

  private void copies(int count) {
    inside(
        () ->
            database
                .sql(
                    """
                    with offers as (
                      insert into product_offering (id, tenant_id, code, kind)
                      select uuidv7(), ?, 'LK-' || lpad(n::text, 2, '0'), 'POSTPAID'
                        from generate_series(1, ?) n
                      returning id, tenant_id
                    )
                    insert into offering_version
                      (id, tenant_id, offering_id, version_no, name, description, channels, segments,
                       requires_codes)
                    select uuidv7(), tenant_id, id, 1, 'Copy', '', '{STAFF}', '{CONSUMER}', '{}'
                      from offers
                    """)
                .params(operator, count)
                .update());
    inside(
        () ->
            database
                .sql(
                    """
                    insert into offering_price
                      (id, tenant_id, offering_version_id, kind, price_per_step, currency,
                       tax_category)
                    select uuidv7(), tenant_id, id, 'RECURRING', 1, 'EUR', 'DEMO-STD'
                      from offering_version where state = 'DRAFT'
                    """)
                .update());
    inside(
        () ->
            database
                .sql(
                    """
                    update offering_version
                       set state = 'PUBLISHED', sellable_from = now() - interval '1 minute',
                           published_by = 'test', published_at = now()
                     where state = 'DRAFT'
                    """)
                .update());
  }

  private Answer delete(Answer version) {
    return call("catalog-manager", HttpMethod.DELETE, VERSIONS + version.id(), version.tag(), null);
  }

  private Answer stranger(HttpMethod method, String path, JsonNode body) {
    return callWith(strangersToken(), method, path, "\"2\"", body);
  }

  private int events(String version) {
    return database
        .sql("select count(*) from outbox_event where tenant_id = ? and event_key = ?")
        .params(operator, UUID.fromString(version).toString())
        .query(Integer.class)
        .single();
  }
}
