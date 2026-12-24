package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.Account;
import dev.chargeline.commerce.adapter.generated.AccountChange;
import dev.chargeline.commerce.adapter.generated.AccountKind;
import dev.chargeline.commerce.adapter.generated.AccountState;
import dev.chargeline.commerce.adapter.generated.Contact;
import dev.chargeline.commerce.adapter.generated.ContactKind;
import dev.chargeline.commerce.adapter.generated.Customer;
import dev.chargeline.commerce.adapter.generated.CustomerChange;
import dev.chargeline.commerce.adapter.generated.CustomerEntry;
import dev.chargeline.commerce.adapter.generated.CustomerKind;
import dev.chargeline.commerce.adapter.generated.CustomerMatch;
import dev.chargeline.commerce.adapter.generated.CustomerSegment;
import dev.chargeline.commerce.adapter.generated.CustomerState;
import dev.chargeline.commerce.adapter.generated.Hidden;
import dev.chargeline.commerce.adapter.generated.NewAccount;
import dev.chargeline.commerce.adapter.generated.NewContact;
import dev.chargeline.commerce.adapter.generated.NewCustomer;
import dev.chargeline.commerce.adapter.generated.ParentCustomer;
import dev.chargeline.commerce.adapter.generated.Risk;
import dev.chargeline.commerce.application.Accounts;
import dev.chargeline.commerce.application.CustomerView;
import dev.chargeline.commerce.application.Customers;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.ContactValue;
import dev.chargeline.commerce.domain.CustomerRefused;
import dev.chargeline.commerce.domain.CustomerRefused.Match;
import dev.chargeline.commerce.domain.CustomerRefused.Reason;
import dev.chargeline.commerce.domain.CycleDay;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.OfferVersion;
import dev.chargeline.commerce.domain.PostalAddress;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class CustomerBodies {

  private static final Pattern AMOUNT = Pattern.compile("-?[0-9]{1,20}(\\.[0-9]{1,20})?");
  private static final BigDecimal IMPOSSIBLE = BigDecimal.ONE.negate();

  private CustomerBodies() {}

  static Customers.NewCustomer read(NewCustomer body) {
    return new Customers.NewCustomer(
        same(dev.chargeline.commerce.domain.CustomerKind.class, body.getKind()),
        body.getName().strip(),
        segment(body.getSegment()),
        body.getParentId(),
        body.getBirthDate(),
        body.getDocumentNumber(),
        body.getContacts().stream().map(CustomerBodies::read).toList(),
        body.getAccount() == null ? null : read(body.getAccount()),
        Boolean.TRUE.equals(body.getKnownAnyway()));
  }

  static Customers.Changes read(CustomerChange body) {
    if (body.equals(new CustomerChange())) {
      throw nothing();
    }
    return new Customers.Changes(
        body.getName() == null ? null : body.getName().strip(),
        segment(body.getSegment()),
        body.getParentId(),
        body.getBirthDate(),
        body.getDocumentNumber(),
        body.getRemove() == null
            ? Set.of()
            : body.getRemove().stream()
                .map(value -> same(Customers.Removed.class, value))
                .collect(Collectors.toUnmodifiableSet()),
        body.getState() != null);
  }

  static ContactValue read(NewContact body) {
    var address = body.getAddress();
    return ContactValue.of(
        same(dev.chargeline.commerce.domain.ContactKind.class, body.getKind()),
        body.getValue(),
        address == null
            ? null
            : new PostalAddress(
                address.getLines().stream().map(String::strip).toList(),
                address.getPostalCode().strip(),
                address.getCity().strip(),
                address.getCountry()));
  }

  static Accounts.Wanted read(NewAccount body) {
    return new Accounts.Wanted(
        same(dev.chargeline.commerce.domain.AccountKind.class, body.getKind()),
        body.getCycleDay(),
        body.getPaymentTermsDays(),
        amount(body.getCreditLimit()),
        segment(body.getSegment()),
        same(dev.chargeline.commerce.domain.Risk.class, body.getRisk()));
  }

  static Accounts.Changes read(AccountChange body) {
    if (body.equals(new AccountChange())) {
      throw nothing();
    }
    if (body.getCurrency() != null || body.getZone() != null || body.getKind() != null) {
      throw new CustomerRefused(Reason.ACCOUNT_FIXED);
    }
    return new Accounts.Changes(
        body.getCycleDay(),
        body.getPaymentTermsDays(),
        amount(body.getCreditLimit()),
        segment(body.getSegment()),
        same(dev.chargeline.commerce.domain.Risk.class, body.getRisk()),
        same(dev.chargeline.commerce.domain.AccountState.class, body.getState()));
  }

  static CustomerEntry listed(Customers.Listed customer) {
    return new CustomerEntry(
            customer.id(),
            same(CustomerKind.class, customer.kind()),
            customer.name(),
            same(CustomerState.class, customer.state()),
            customer.accounts())
        .account(customer.account());
  }

  static List<CustomerMatch> matches(List<Match> matches) {
    return matches.stream()
        .map(
            match ->
                new CustomerMatch(
                    match.id(),
                    match.name(),
                    same(CustomerKind.class, match.kind()),
                    same(CustomerState.class, match.state()),
                    same(CustomerMatch.ByEnum.class, match.by())))
        .toList();
  }

  static Customer customer(CustomerView customer, Instant now) {
    return new Customer(
            customer.id(),
            String.valueOf(customer.version()),
            same(CustomerKind.class, customer.kind()),
            customer.name(),
            same(CustomerSegment.class, customer.segment()),
            same(CustomerState.class, customer.state()),
            customer.contacts().stream().map(CustomerBodies::contact).toList(),
            customer.accounts().stream().map(account -> account(account, now)).toList(),
            customer.createdAt())
        .parent(
            customer.parentId() == null
                ? null
                : new ParentCustomer(customer.parentId(), customer.parentName()))
        .birthDate(same(Hidden.class, customer.birthDate()))
        .document(same(Hidden.class, customer.document()))
        .closedAt(customer.closedAt())
        .erasedAt(customer.erasedAt());
  }

  static Account account(BillingAccount account, Instant now) {
    CycleDay cycle = account.cycle(now);
    return new Account(
            account.id(),
            account.customerId(),
            String.valueOf(account.version()),
            account.number(),
            same(AccountKind.class, account.kind()),
            account.currency(),
            account.zone(),
            cycle.day(),
            account.paymentTermsDays(),
            same(CustomerSegment.class, account.segment()),
            same(Risk.class, account.risk()),
            same(AccountState.class, account.state()),
            account.openedAt())
        .nextCycleDay(cycle.next())
        .nextCycleFrom(cycle.nextFrom())
        .creditLimit(
            account.creditLimit() == null
                ? null
                : OfferBodies.money(
                    account.creditLimit(), OfferVersion.digitsOf(account.currency())))
        .closedAt(account.closedAt());
  }

  private static Contact contact(CustomerView.Contact contact) {
    return new Contact(
            contact.id(),
            same(ContactKind.class, contact.kind()),
            contact.unreadable(),
            contact.primary())
        .shown(contact.shown())
        .verifiedAt(contact.verifiedAt());
  }

  private static BigDecimal amount(String text) {
    if (text == null) {
      return null;
    }
    return AMOUNT.matcher(text).matches() ? new BigDecimal(text) : IMPOSSIBLE;
  }

  private static dev.chargeline.commerce.domain.CustomerSegment segment(CustomerSegment segment) {
    return same(dev.chargeline.commerce.domain.CustomerSegment.class, segment);
  }

  private static <T extends Enum<T>> T same(Class<T> kind, Enum<?> value) {
    return value == null ? null : Enum.valueOf(kind, value.name());
  }

  private static CustomerRefused nothing() {
    return CustomerRefused.because(
        List.of(new Fault("change.empty", "", "Say what is to be changed.")));
  }
}
