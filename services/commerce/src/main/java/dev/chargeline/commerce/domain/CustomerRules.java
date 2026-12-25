package dev.chargeline.commerce.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class CustomerRules {

  public static final int MOST_CONTACTS = 20;
  public static final int MOST_ACCOUNTS = 100;

  private static final int DEEPEST = 3;
  private static final String PARENT = "/parentId";

  private static final int LONGEST_NAME = 120;
  private static final int LONGEST_EMAIL = 254;
  private static final int FULL_AGE = 18;
  private static final int MOST_TERMS = 60;
  private static final int MOST_LINES = 3;
  private static final int LONGEST_LINE = 80;
  private static final int LONGEST_POSTAL_CODE = 12;
  private static final int LONGEST_CITY = 60;
  private static final BigDecimal LIMIT_END = new BigDecimal("1000000000");
  private static final LocalDate OLDEST = LocalDate.of(1900, 1, 1);

  private static final Pattern UNSEEN =
      Pattern.compile("[\\p{Cc}\\p{Cs}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069]");
  private static final Pattern EMAIL =
      Pattern.compile(
          "[\\p{L}\\p{N}.!#$%&'*+/=?^_`{|}~-]{1,64}@(?:[\\p{L}\\p{N}-]{1,63}\\.)+\\p{L}{2,63}");
  private static final Pattern PHONE = Pattern.compile("\\+[1-9][0-9]{6,14}");
  private static final Pattern DOCUMENT = Pattern.compile("[A-Z0-9]{3,40}");
  private static final Pattern COUNTRY = Pattern.compile("[A-Z]{2}");

  private final LocalDate today;
  private final int currencyDigits;
  private final List<Fault> faults = new ArrayList<>();

  public CustomerRules(LocalDate today, int currencyDigits) {
    this.today = today;
    this.currencyDigits = currencyDigits;
  }

  public static String documentText(String number) {
    return "document " + tidyDocument(number);
  }

  public void finish() {
    if (!faults.isEmpty()) {
      throw CustomerRefused.because(faults);
    }
  }

  public void name(String name) {
    refuse(name.isBlank(), "name.missing", "/name", "Give the customer a name.");
    refuse(
        name.codePointCount(0, name.length()) > LONGEST_NAME,
        "name.too-long",
        "/name",
        "A name has up to 120 characters.");
    refuse(
        UNSEEN.matcher(name).find(),
        "name.invalid",
        "/name",
        "The name has a character that cannot be seen.");
  }

  public void birthDate(LocalDate date) {
    refuse(
        date != null && (date.isBefore(OLDEST) || date.isAfter(today)),
        "birth-date.invalid",
        "/birthDate",
        "A birth date is between 1900 and today.");
  }

  public void document(String number) {
    refuse(
        number != null && !DOCUMENT.matcher(tidyDocument(number)).matches(),
        "document.invalid",
        "/documentNumber",
        "A document number has 3 to 40 letters and digits.");
  }

  public void contacts(List<ContactValue> contacts) {
    if (contacts.size() > MOST_CONTACTS) {
      tooManyContacts("/contacts");
      return;
    }
    for (int row = 0; row < contacts.size(); row++) {
      String place = "/contacts/" + row;
      contact(contacts.get(row), place + "/value", place + "/address");
    }
  }

  public void contact(ContactValue contact, int already) {
    contact(contact, "/value", "/address");
    if (already >= MOST_CONTACTS) {
      tooManyContacts("/kind");
    }
  }

  public void lookup(ContactValue email) {
    refuseEmail(email, "/email");
  }

  public void parent(
      CustomerKind kind, CustomerKind parentKind, CustomerState parentState, int levels) {
    if (parentKind == null) {
      refuse(true, "parent.unknown", PARENT, "There is no such organisation.");
      return;
    }
    refuse(
        kind != CustomerKind.ORGANISATION
            || parentKind != CustomerKind.ORGANISATION
            || parentState != CustomerState.ACTIVE,
        "parent.not-possible",
        PARENT,
        "Only an organisation has another one above it, and that one is not closed.");
    refuse(levels > DEEPEST, "parent.too-deep", PARENT, "Organisations have up to three levels.");
  }

  public void postpaidNeedsAnAdult(CustomerKind kind, LocalDate birthDate) {
    if (kind == CustomerKind.ORGANISATION) {
      return;
    }
    refuse(
        birthDate == null,
        "birth-date.needed",
        "/birthDate",
        "A person needs a birth date to be billed afterwards.");
    refuse(
        birthDate != null
            && !birthDate.isAfter(today)
            && birthDate.plusYears(FULL_AGE).isAfter(today),
        "birth-date.too-young",
        "/birthDate",
        "A person is billed afterwards from the age of 18 on. Open a prepaid account.");
  }

  public static boolean isOfAge(CustomerKind kind, LocalDate birthDate, LocalDate today) {
    return kind == CustomerKind.ORGANISATION
        || (birthDate != null && !birthDate.plusYears(FULL_AGE).isAfter(today));
  }

  public void account(AccountTerms terms, String place) {
    refuse(
        terms.cycleDay() < 1 || terms.cycleDay() > 31,
        "cycle-day.invalid",
        place + "/cycleDay",
        "Choose a day between 1 and 31.");
    refuse(
        terms.paymentTermsDays() < 0 || terms.paymentTermsDays() > MOST_TERMS,
        "payment-terms.invalid",
        place + "/paymentTermsDays",
        "Choose between 0 and 60 days.");
    BigDecimal limit = terms.creditLimit();
    if (terms.kind() == AccountKind.PREPAID) {
      refuse(
          limit != null,
          "credit-limit.prepaid",
          place + "/creditLimit",
          "Only a postpaid account has a credit limit.");
      return;
    }
    refuse(
        limit.signum() < 0
            || limit.compareTo(LIMIT_END) >= 0
            || limit.stripTrailingZeros().scale() > currencyDigits,
        "credit-limit.invalid",
        place + "/creditLimit",
        "Give an amount from 0 on, with up to " + currencyDigits + " digits after the point.");
  }

  public void tooManyAccounts(int already) {
    refuse(
        already >= MOST_ACCOUNTS,
        "accounts.too-many",
        "/kind",
        "A customer has up to 100 accounts. Create an organisation below this one.");
  }

  public void refuse(boolean wrong, String code, String pointer, String detail) {
    if (wrong) {
      faults.add(new Fault(code, pointer, detail));
    }
  }

  private void contact(ContactValue contact, String valuePlace, String addressPlace) {
    boolean postal = contact.kind() == ContactKind.ADDRESS;
    refuse(
        postal ? contact.text() != null : contact.address() != null,
        "contact.mixed",
        postal ? valuePlace : addressPlace,
        "An address has its own fields, everything else a value.");
    switch (contact.kind()) {
      case EMAIL -> refuseEmail(contact, valuePlace);
      case PHONE ->
          refuse(
              contact.text() == null || !PHONE.matcher(contact.text()).matches(),
              "phone.invalid",
              valuePlace,
              "Start with + and the country code, then 7 to 15 digits in all.");
      case ADDRESS ->
          refuse(
              !isPossible(contact.address()),
              "address.invalid",
              addressPlace,
              "An address needs one to three lines, a postal code, a city and a country of two capital letters.");
    }
  }

  private void refuseEmail(ContactValue email, String place) {
    refuse(
        email.text() == null
            || email.text().length() > LONGEST_EMAIL
            || !EMAIL.matcher(email.text()).matches(),
        "email.invalid",
        place,
        "This is not an email address.");
  }

  private void tooManyContacts(String place) {
    refuse(true, "contacts.too-many", place, "A customer has up to 20 contacts.");
  }

  private static boolean isPossible(PostalAddress address) {
    return address != null
        && !address.lines().isEmpty()
        && address.lines().size() <= MOST_LINES
        && address.lines().stream().allMatch(line -> isText(line, LONGEST_LINE))
        && isText(address.postalCode(), LONGEST_POSTAL_CODE)
        && isText(address.city(), LONGEST_CITY)
        && COUNTRY.matcher(address.country()).matches();
  }

  private static boolean isText(String text, int longest) {
    return !text.isBlank() && text.length() <= longest && !UNSEEN.matcher(text).find();
  }

  private static String tidyDocument(String number) {
    return number.replaceAll("[ ./-]", "").toUpperCase(Locale.ROOT);
  }
}
