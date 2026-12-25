package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.ContactKind.ADDRESS;
import static dev.chargeline.commerce.domain.ContactKind.EMAIL;
import static dev.chargeline.commerce.domain.ContactKind.PHONE;
import static dev.chargeline.commerce.domain.CustomerKind.INDIVIDUAL;
import static dev.chargeline.commerce.domain.CustomerKind.ORGANISATION;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class CustomerRulesTest {

  private static final LocalDate TODAY = LocalDate.of(2027, 1, 16);

  @ParameterizedTest
  @CsvSource({
    "2009-01-16, ''",
    "2009-01-17, birth-date.too-young",
    "2027-01-16, birth-date.too-young",
    "2027-01-17, ''",
    ", birth-date.needed"
  })
  void aPersonIsBilledAfterwardsFromTheEighteenthBirthdayOn(LocalDate born, String fault) {
    assertThat(faults(rules -> rules.postpaidNeedsAnAdult(INDIVIDUAL, born)))
        .isEqualTo(fault.isEmpty() ? List.of() : List.of(fault + " /birthDate"));
    assertThat(faults(rules -> rules.postpaidNeedsAnAdult(ORGANISATION, born))).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"2009-01-16, true", "2009-01-17, false", ", false"})
  void aPersonIsOfAgeFromTheEighteenthBirthdayOnAndACompanyAlways(LocalDate born, boolean ofAge) {
    assertThat(CustomerRules.isOfAge(INDIVIDUAL, born, TODAY)).isEqualTo(ofAge);
    assertThat(CustomerRules.isOfAge(ORGANISATION, born, TODAY)).isTrue();
  }

  @ParameterizedTest
  @CsvSource({
    ", true",
    "1900-01-01, true",
    "1899-12-31, false",
    "2027-01-16, true",
    "2027-01-17, false"
  })
  void aBirthDateIsBetween1900AndToday(LocalDate born, boolean possible) {
    assertThat(faults(rules -> rules.birthDate(born)).isEmpty()).isEqualTo(possible);
  }

  @ParameterizedTest
  @ValueSource(ints = {'\u0000', '\n', '\u2028', '\u202e', '\u2066', 0xD800})
  void aNameHasNoCharacterThatCannotBeSeen(int letter) {
    String name = "Mira" + Character.toString(letter) + "Thorne";

    assertThat(faults(rules -> rules.name(name))).containsExactly("name.invalid /name");
  }

  @Test
  void aNameHasUpTo120Characters() {
    assertThat(faults(rules -> rules.name("🦊".repeat(120)))).isEmpty();
    assertThat(faults(rules -> rules.name("🦊".repeat(121))))
        .containsExactly("name.too-long /name");
    assertThat(faults(rules -> rules.name("Zoë O'Neil-أحمد 李"))).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "L01X00T47, true",
    "l01x 00-t47, true",
    "A.1/2, true",
    "A1, false",
    "'- - -', false",
    "ÄB12, false"
  })
  void aDocumentNumberHasLettersAndDigits(String number, boolean possible) {
    assertThat(faults(rules -> rules.document(number)).isEmpty()).isEqualTo(possible);
    assertThat(faults(rules -> rules.document(null))).isEmpty();
    assertThat(faults(rules -> rules.document("A".repeat(40)))).isEmpty();
    assertThat(faults(rules -> rules.document("A".repeat(41)))).isNotEmpty();
  }

  @Test
  void theSameDocumentGivesTheSameText() {
    assertThat(CustomerRules.documentText("l01x 00-t47"))
        .isEqualTo(CustomerRules.documentText("L01X00T47"))
        .isNotEqualTo("L01X00T47");
  }

  static Stream<ContactValue> possibleContacts() {
    return Stream.of(
        contact(EMAIL, " Mira@example.com "),
        contact(EMAIL, "a".repeat(64) + "@" + ("b".repeat(61) + ".").repeat(3) + "org"),
        contact(PHONE, "+999 (555) 01-00"),
        contact(PHONE, "+1234567"),
        contact(PHONE, "+123456789012345"),
        address(List.of("Harbour Lane 7"), "20457", "Fieldport", "DE"),
        address(List.of("One", "Two", "x".repeat(80)), "1".repeat(12), "y".repeat(60), "US"));
  }

  @ParameterizedTest
  @MethodSource("possibleContacts")
  void aContactIsTaken(ContactValue contact) {
    assertThat(faults(rules -> rules.contact(contact, 19))).isEmpty();
  }

  static Stream<ContactValue> impossibleContacts() {
    return Stream.of(
        contact(EMAIL, null),
        contact(EMAIL, "mira@example"),
        contact(EMAIL, "a".repeat(65) + "@example.com"),
        contact(EMAIL, "a".repeat(64) + "@" + ("b".repeat(61) + ".").repeat(3) + "info"),
        contact(PHONE, null),
        contact(PHONE, "+123456"),
        contact(PHONE, "+1234567890123456"),
        contact(PHONE, "+0234567"),
        contact(ADDRESS, null),
        address(List.of(), "20457", "Fieldport", "DE"),
        address(List.of("1", "2", "3", "4"), "20457", "Fieldport", "DE"),
        address(List.of("x".repeat(81)), "20457", "Fieldport", "DE"),
        address(List.of("Harbour\nLane"), "20457", "Fieldport", "DE"),
        address(List.of("Harbour Lane"), "1".repeat(13), "Fieldport", "DE"),
        address(List.of("Harbour Lane"), "20457", "y".repeat(61), "DE"),
        address(List.of("Harbour Lane"), " ", "Fieldport", "DE"),
        address(List.of("Harbour Lane"), "20457", "Fieldport", "de"));
  }

  @ParameterizedTest
  @MethodSource("impossibleContacts")
  void aContactIsRefusedAtItsOwnField(ContactValue contact) {
    String expected =
        switch (contact.kind()) {
          case EMAIL -> "email.invalid /contacts/0/value";
          case PHONE -> "phone.invalid /contacts/0/value";
          case ADDRESS -> "address.invalid /contacts/0/address";
        };

    assertThat(faults(rules -> rules.contacts(List.of(contact)))).containsExactly(expected);
  }

  @Test
  void aContactIsEitherAnAddressOrAValue() {
    PostalAddress place = new PostalAddress(List.of("Harbour Lane"), "20457", "Fieldport", "DE");

    assertThat(
            faults(rules -> rules.contact(new ContactValue(EMAIL, "mira@example.com", place), 0)))
        .containsExactly("contact.mixed /address");
    assertThat(faults(rules -> rules.contact(new ContactValue(ADDRESS, "somewhere", place), 0)))
        .containsExactly("contact.mixed /value");
  }

  @Test
  void aCustomerHasUpToTwentyContactsAndAHundredAccounts() {
    ContactValue email = contact(EMAIL, "mira@example.com");

    assertThat(faults(rules -> rules.contacts(Collections.nCopies(20, email)))).isEmpty();
    assertThat(faults(rules -> rules.contacts(Collections.nCopies(21, email))))
        .containsExactly("contacts.too-many /contacts");
    assertThat(faults(rules -> rules.contact(email, 20)))
        .containsExactly("contacts.too-many /kind");
    assertThat(faults(rules -> rules.tooManyAccounts(99))).isEmpty();
    assertThat(faults(rules -> rules.tooManyAccounts(100)))
        .containsExactly("accounts.too-many /kind");
  }

  @ParameterizedTest
  @CsvSource({
    "1, 0, 0, ''",
    "31, 60, 999999999.99, ''",
    "0, 14, 200, cycle-day.invalid /cycleDay",
    "32, 14, 200, cycle-day.invalid /cycleDay",
    "1, -1, 200, payment-terms.invalid /paymentTermsDays",
    "1, 61, 200, payment-terms.invalid /paymentTermsDays",
    "1, 14, -0.01, credit-limit.invalid /creditLimit",
    "1, 14, 1000000000, credit-limit.invalid /creditLimit",
    "1, 14, 200.001, credit-limit.invalid /creditLimit",
    "1, 14, 200.100, ''"
  })
  void theTermsOfAnAccountHaveTheirRange(
      int cycleDay, int paymentTerms, BigDecimal limit, String fault) {
    AccountTerms terms =
        AccountTerms.of(
            AccountKind.POSTPAID, cycleDay, paymentTerms, limit, CustomerSegment.CONSUMER, null);

    assertThat(faults(rules -> rules.account(terms, "")))
        .isEqualTo(fault.isEmpty() ? List.of() : List.of(fault));
  }

  @Test
  void anAccountWithoutTermsGetsTheUsualOnes() {
    AccountTerms person =
        AccountTerms.of(AccountKind.POSTPAID, 1, null, null, CustomerSegment.CONSUMER, null);
    AccountTerms business =
        AccountTerms.of(AccountKind.PREPAID, 1, null, null, CustomerSegment.BUSINESS, Risk.HIGH);

    assertThat(person)
        .isEqualTo(
            new AccountTerms(
                AccountKind.POSTPAID,
                1,
                14,
                new BigDecimal("200.00"),
                CustomerSegment.CONSUMER,
                Risk.LOW));
    assertThat(business)
        .isEqualTo(
            new AccountTerms(
                AccountKind.PREPAID, 1, 30, null, CustomerSegment.BUSINESS, Risk.HIGH));
  }

  @ParameterizedTest
  @CsvSource({
    "ORGANISATION, ORGANISATION, ACTIVE, 3, ''",
    "ORGANISATION, ORGANISATION, ACTIVE, 4, parent.too-deep",
    "ORGANISATION, ORGANISATION, CLOSED, 2, parent.not-possible",
    "ORGANISATION, INDIVIDUAL, ACTIVE, 2, parent.not-possible",
    "INDIVIDUAL, ORGANISATION, ACTIVE, 2, parent.not-possible",
    "ORGANISATION, , , 1, parent.unknown"
  })
  void onlyAnActiveOrganisationIsAboveAnother(
      CustomerKind kind, CustomerKind parent, CustomerState state, int levels, String fault) {
    assertThat(faults(rules -> rules.parent(kind, parent, state, levels)))
        .isEqualTo(fault.isEmpty() ? List.of() : List.of(fault + " /parentId"));
  }

  private static List<String> faults(Consumer<CustomerRules> check) {
    CustomerRules rules = new CustomerRules(TODAY, 2);
    check.accept(rules);
    try {
      rules.finish();
      return List.of();
    } catch (CustomerRefused refused) {
      return refused.faults().stream().map(fault -> fault.code() + " " + fault.pointer()).toList();
    }
  }

  private static ContactValue contact(ContactKind kind, String text) {
    return ContactValue.of(kind, text, null);
  }

  private static ContactValue address(
      List<String> lines, String postalCode, String city, String country) {
    return ContactValue.of(ADDRESS, null, new PostalAddress(lines, postalCode, city, country));
  }
}
