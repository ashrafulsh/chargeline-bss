package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.Accounts.Wanted;
import dev.chargeline.commerce.application.Customers.NewCustomer;
import dev.chargeline.commerce.domain.AccountKind;
import dev.chargeline.commerce.domain.ContactKind;
import dev.chargeline.commerce.domain.ContactValue;
import dev.chargeline.commerce.domain.CustomerKind;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.PostalAddress;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Outbox;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("demo")
class DemoCustomers {

  private static final Clock OPENING =
      Clock.fixed(Instant.parse("2026-10-01T08:00:00Z"), ZoneOffset.UTC);

  private final DemoOperators operators;
  private final Customers customers;
  private final TransactionTemplate transaction;

  DemoCustomers(
      DemoOperators operators,
      CustomerTable customerTable,
      AccountTable accountTable,
      PrivateValues values,
      TransactionTemplate transaction,
      Audit audit,
      Outbox outbox,
      MeterRegistry metrics) {
    this.operators = operators;
    this.transaction = transaction;
    Accounts accounts =
        new Accounts(accountTable, customerTable, values, transaction, audit, outbox, OPENING);
    this.customers =
        new Customers(customerTable, accounts, values, transaction, audit, OPENING, metrics);
  }

  @EventListener(ApplicationReadyEvent.class)
  void open() {
    operators.fill(
        "customers",
        Map.of(
            "larkfield",
            () -> onlyOnce(this::larkfield),
            "quillon",
            () -> onlyOnce(this::quillon)));
  }

  private boolean onlyOnce(Runnable arrivals) {
    transaction.executeWithoutResult(
        status -> {
          if (customers.page("", null, null, 1).isEmpty()) {
            arrivals.run();
          }
        });
    return true;
  }

  private void larkfield() {
    person(
        "Mira Thorne",
        "1990-04-12",
        "+999 555 0100",
        home("Harbour Lane 7", "20457", "Fieldport", "DE"),
        postpaid(1));
    person(
        "Tobias Wren",
        "2001-09-03",
        "+999 555 0101",
        home("Mill Row 22", "20459", "Fieldport", "DE"),
        new Wanted(AccountKind.PREPAID, 1, null, null, null, null));
    person(
        "Ilse Marquardt",
        "1978-11-30",
        "+999 555 0102",
        home("Orchard Street 3", "21335", "Lindenau", "DE"),
        postpaid(31));
    person(
        "Piet Halloran",
        "1969-02-18",
        "+999 555 0103",
        home("Quay 14", "20457", "Fieldport", "DE"),
        postpaid(1));
    person(
        "Suda Varga",
        "1985-07-25",
        "+999 555 0104",
        home("Tower Road 118", "21337", "Lindenau", "DE"),
        postpaid(1));
    person(
        "Juno Abel",
        "1996-12-08",
        "+999 555 0105",
        home("Garden Walk 9", "20459", "Fieldport", "DE"),
        postpaid(1));
    UUID group = company("Brackwater Logistics GmbH", null, "+999 555 0200", "Dock Road 1");
    company("Brackwater Harbour Services GmbH", group, "+999 555 0201", "Dock Road 3");
    company("Brackwater Cold Storage GmbH", group, "+999 555 0202", "Dock Road 40");
  }

  private void quillon() {
    person(
        "Dale Ostrow",
        "1982-05-06",
        "+999 556 0300",
        home("410 Alder Avenue", "10999", "Quillon Falls", "US"),
        postpaid(15));
  }

  private void person(
      String name, String born, String phone, ContactValue address, Wanted account) {
    customers.create(
        new NewCustomer(
            CustomerKind.INDIVIDUAL,
            name,
            CustomerSegment.CONSUMER,
            null,
            LocalDate.parse(born),
            null,
            contacts(name, phone, address),
            account,
            false),
        () -> {});
  }

  private UUID company(String name, UUID parent, String phone, String street) {
    return customers
        .create(
            new NewCustomer(
                CustomerKind.ORGANISATION,
                name,
                CustomerSegment.BUSINESS,
                parent,
                null,
                null,
                contacts(
                    name.replace(" GmbH", ""), phone, home(street, "20457", "Fieldport", "DE")),
                postpaid(1),
                false),
            () -> {})
        .id();
  }

  private static List<ContactValue> contacts(String name, String phone, ContactValue address) {
    return List.of(
        ContactValue.of(
            ContactKind.EMAIL,
            name.toLowerCase(Locale.ROOT).replace(' ', '.') + "@example.com",
            null),
        ContactValue.of(ContactKind.PHONE, phone, null),
        address);
  }

  private static ContactValue home(String street, String postalCode, String city, String country) {
    return ContactValue.of(
        ContactKind.ADDRESS, null, new PostalAddress(List.of(street), postalCode, city, country));
  }

  private static Wanted postpaid(int cycleDay) {
    return new Wanted(AccountKind.POSTPAID, cycleDay, null, null, null, null);
  }
}
