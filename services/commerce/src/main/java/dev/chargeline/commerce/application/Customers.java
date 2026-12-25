package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.CustomerTable.Above;
import dev.chargeline.commerce.application.CustomerTable.Sealed;
import dev.chargeline.commerce.application.CustomerTable.SealedContact;
import dev.chargeline.commerce.application.CustomerView.Veil;
import dev.chargeline.commerce.domain.AccountKind;
import dev.chargeline.commerce.domain.AccountState;
import dev.chargeline.commerce.domain.AccountTerms;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.ContactKind;
import dev.chargeline.commerce.domain.ContactValue;
import dev.chargeline.commerce.domain.CustomerKind;
import dev.chargeline.commerce.domain.CustomerRefused;
import dev.chargeline.commerce.domain.CustomerRefused.Match;
import dev.chargeline.commerce.domain.CustomerRefused.Reason;
import dev.chargeline.commerce.domain.CustomerRules;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.CustomerState;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.PrivateField;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.Change.Secret;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Customers {

  public record Listed(
      UUID mark,
      UUID id,
      CustomerKind kind,
      String name,
      CustomerState state,
      String account,
      int accounts) {}

  public record NewCustomer(
      CustomerKind kind,
      String name,
      CustomerSegment segment,
      UUID parentId,
      LocalDate birthDate,
      String document,
      List<ContactValue> contacts,
      Accounts.Wanted account,
      boolean knownAnyway) {}

  public enum Removed {
    PARENT,
    BIRTH_DATE,
    DOCUMENT
  }

  public record Changes(
      String name,
      CustomerSegment segment,
      UUID parentId,
      LocalDate birthDate,
      String document,
      Set<Removed> remove,
      boolean close) {

    boolean touches(Removed value) {
      return remove.contains(value) || given(value) != null;
    }

    boolean contradict() {
      return remove.stream().anyMatch(value -> given(value) != null);
    }

    private Object given(Removed value) {
      return switch (value) {
        case PARENT -> parentId;
        case BIRTH_DATE -> birthDate;
        case DOCUMENT -> document;
      };
    }
  }

  private static final String NAME_LEFT = "Erased customer";
  private static final Pattern NUMBER = Pattern.compile("[A-Za-z][A-Za-z0-9]{1,3}-[0-9]*");
  private static final int REVEALS_AN_HOUR = 30;
  private static final int MANY_REVEALS = 20;

  private final CustomerTable customers;
  private final Accounts accounts;
  private final PrivateValues values;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Clock clock;
  private final MeterRegistry metrics;
  private final Counter manyReveals;

  Customers(
      CustomerTable customers,
      Accounts accounts,
      PrivateValues values,
      TransactionTemplate transaction,
      Audit audit,
      Clock clock,
      MeterRegistry metrics) {
    this.customers = customers;
    this.accounts = accounts;
    this.values = values;
    this.transaction = transaction;
    this.audit = audit;
    this.clock = clock;
    this.metrics = metrics;
    this.manyReveals = metrics.counter("cl.reveal.many");
  }

  public static boolean isNumber(String beginning) {
    return NUMBER.matcher(beginning).matches();
  }

  public List<Listed> page(String beginning, String kind, UUID after, int size) {
    return transaction.execute(
        status ->
            isNumber(beginning)
                ? customers.byNumber(beginning, kind, after, size)
                : customers.byName(beginning, kind, after, size));
  }

  public List<Match> withEmail(String address) {
    return transaction.execute(
        status -> {
          ContactValue email = ContactValue.of(ContactKind.EMAIL, address, null);
          CustomerRules rules = accounts.rules();
          rules.lookup(email);
          rules.finish();
          return customers.same(List.of(values.token(email)), null);
        });
  }

  public CustomerView customer(UUID id) {
    return transaction.execute(status -> view(id));
  }

  public CustomerView create(NewCustomer wanted, Runnable mayRaise) {
    return transaction.execute(
        status -> {
          UUID id = Uuid7.at(now());
          AccountTerms account =
              wanted.account() == null ? null : wanted.account().forA(wanted.segment());
          if (wanted.parentId() != null) {
            customers.lockTheTree();
          }
          check(id, wanted, account);
          if (account != null && account.raisesTheUsualLimit()) {
            mayRaise.run();
          }
          if (!wanted.knownAnyway()) {
            refuseWhoLooksKnown(wanted);
          }
          customers.insert(
              id,
              wanted.kind(),
              new Sealed(
                  wanted.name(),
                  wanted.segment(),
                  wanted.parentId(),
                  values.sealedBirthDate(id, wanted.birthDate()),
                  values.sealedDocument(id, wanted.document()),
                  values.documentToken(wanted.document())),
              sealed(wanted.contacts()),
              now());
          BillingAccount opened = account == null ? null : accounts.inserted(id, account);
          Map<String, Object> entry =
              entry(wanted.name(), wanted.segment(), wanted.parentId(), CustomerState.ACTIVE);
          entry.put("kind", wanted.kind().name());
          entry.put("birthDate", secret(wanted.birthDate()));
          entry.put("document", secret(wanted.document()));
          entry.put(
              "contacts",
              wanted.contacts().stream().map(contact -> contact.kind().name()).toList());
          audit.record(about("customer.create", id).to(entry));
          if (opened != null) {
            accounts.told(opened);
          }
          return view(id);
        });
  }

  public CustomerView change(UUID id, long version, Changes changes) {
    return transaction.execute(
        status -> {
          if (changes.parentId() != null) {
            customers.lockTheTree();
          }
          CustomerRow before = toChange(id);
          Sealed now = changed(before, changes);
          if (before.version() != version) {
            throw new CustomerRefused(Reason.CHANGED);
          }
          if (changes.close()
              && before.accounts().stream().anyMatch(it -> it.state() != AccountState.CLOSED)) {
            throw new CustomerRefused(Reason.HAS_ACCOUNT);
          }
          CustomerState state = changes.close() ? CustomerState.CLOSED : before.state();
          customers.save(id, now, state, now());
          if (!now.name().equals(before.name())) {
            accounts.tellTheNewName(id);
          }
          Map<String, Object> after = entry(now.name(), now.segment(), now.parentId(), state);
          if (changes.touches(Removed.BIRTH_DATE)) {
            after.put("birthDate", secret(changes.birthDate()));
          }
          if (changes.touches(Removed.DOCUMENT)) {
            after.put("document", secret(changes.document()));
          }
          audit.record(
              about(changes.close() ? "customer.close" : "customer.change", id)
                  .from(entry(before.name(), before.segment(), before.parentId(), before.state()))
                  .to(after));
          return view(id);
        });
  }

  public CustomerView addContact(UUID id, ContactValue contact) {
    return transaction.execute(
        status -> {
          CustomerRow customer = toChange(id);
          CustomerRules rules = accounts.rules();
          rules.contact(contact, customer.contacts().size());
          rules.finish();
          UUID added = Uuid7.at(now());
          boolean first =
              customer.contacts().stream().noneMatch(known -> known.kind() == contact.kind());
          customers.addContact(id, values.sealed(added, contact, first), now());
          audit.record(
              about("contact.add", id)
                  .to(
                      Map.of(
                          "contact",
                          added.toString(),
                          "kind",
                          contact.kind().name(),
                          "value",
                          new Secret(contact.revealed()))));
          return view(id);
        });
  }

  public void deleteContact(UUID id, UUID contact) {
    transaction.executeWithoutResult(
        status -> {
          CustomerRow customer = toChange(id);
          CustomerRow.Contact gone = contact(customer, contact);
          if (gone.primary()
              && customer.contacts().stream().filter(it -> it.kind() == gone.kind()).count() > 1) {
            throw new CustomerRefused(Reason.CONTACT_PRIMARY);
          }
          customers.deleteContact(id, contact);
          audit.record(about("contact.delete", id).from(entry(gone)));
        });
  }

  public CustomerView makePrimary(UUID id, UUID contact) {
    return transaction.execute(
        status -> {
          CustomerRow.Contact first = contact(toChange(id), contact);
          if (!first.primary()) {
            customers.makePrimary(id, first);
            audit.record(about("contact.primary", id).to(entry(first)));
          }
          return view(id);
        });
  }

  public String reveal(UUID id, PrivateField field, UUID contact, String reason, String person) {
    if (field == PrivateField.CONTACT && contact == null) {
      throw CustomerRefused.because(
          List.of(new Fault("contact.needed", "/contactId", "Say which contact.")));
    }
    String value =
        transaction.execute(
            status -> {
              CustomerRow customer = customers.customer(id).orElseThrow(Customers::unknown);
              String shown = shown(customer, field, contact);
              Map<String, Object> what = new HashMap<>(Map.of("field", field.name()));
              if (field == PrivateField.CONTACT) {
                what.put("contact", contact.toString());
              }
              audit.record(about("customer.reveal", id).to(what).because(reason));
              int reveals = customers.revealsOfTheLastHour(person);
              if (reveals > REVEALS_AN_HOUR) {
                throw new CustomerRefused(Reason.REVEAL_LIMIT);
              }
              if (reveals > MANY_REVEALS) {
                manyReveals.increment();
              }
              return shown;
            });
    metrics.counter("cl.reveal", "field", field.name()).increment();
    return value;
  }

  public void erase(UUID id, String name, String reason) {
    transaction.executeWithoutResult(
        status -> {
          CustomerRow customer = customers.customerToChange(id).orElseThrow(Customers::unknown);
          if (customer.erasedAt() != null) {
            throw new CustomerRefused(Reason.ERASED);
          }
          if (customer.state() != CustomerState.CLOSED) {
            throw new CustomerRefused(Reason.NOT_CLOSED);
          }
          if (!customer.name().equals(name.strip())) {
            throw new CustomerRefused(Reason.NAME_DIFFERS);
          }
          customers.erase(id, NAME_LEFT, now());
          accounts.tellTheNewName(id);
          audit.record(about("customer.erase", id).because(reason));
        });
  }

  private void check(UUID id, NewCustomer wanted, AccountTerms account) {
    CustomerRules rules = accounts.rules();
    rules.name(wanted.name());
    rules.birthDate(wanted.birthDate());
    rules.document(wanted.document());
    rules.contacts(wanted.contacts());
    if (account != null) {
      rules.account(account, "/account");
      if (account.kind() == AccountKind.POSTPAID) {
        rules.postpaidNeedsAnAdult(wanted.kind(), wanted.birthDate());
      }
    }
    if (wanted.parentId() != null) {
      parent(rules, id, wanted.kind(), wanted.parentId());
    }
    rules.finish();
  }

  private Sealed changed(CustomerRow before, Changes changes) {
    CustomerRules rules = accounts.rules();
    String name = changes.name() == null ? before.name() : changes.name();
    rules.name(name);
    rules.birthDate(changes.birthDate());
    rules.document(changes.document());
    rules.refuse(
        changes.contradict(),
        "remove.contradicts",
        "/remove",
        "Give a new value or take the old one away, not both.");
    if (changes.touches(Removed.BIRTH_DATE)
        && before.accounts().stream().anyMatch(it -> it.kind() == AccountKind.POSTPAID)) {
      rules.postpaidNeedsAnAdult(before.kind(), changes.birthDate());
    }
    if (changes.parentId() != null && !changes.parentId().equals(before.parentId())) {
      parent(rules, before.id(), before.kind(), changes.parentId());
    }
    rules.finish();
    boolean document = changes.touches(Removed.DOCUMENT);
    return new Sealed(
        name,
        changes.segment() == null ? before.segment() : changes.segment(),
        changes.touches(Removed.PARENT) ? changes.parentId() : before.parentId(),
        changes.touches(Removed.BIRTH_DATE)
            ? values.sealedBirthDate(before.id(), changes.birthDate())
            : before.birthDate(),
        document ? values.sealedDocument(before.id(), changes.document()) : before.document(),
        document ? values.documentToken(changes.document()) : before.documentToken());
  }

  private void parent(CustomerRules rules, UUID child, CustomerKind kind, UUID parent) {
    Above above = customers.above(child, parent);
    if (above.circle()) {
      throw new CustomerRefused(Reason.PARENT_CYCLE);
    }
    rules.parent(kind, above.kind(), above.state(), above.levels());
  }

  private void refuseWhoLooksKnown(NewCustomer wanted) {
    List<byte[]> emails =
        wanted.contacts().stream()
            .filter(contact -> contact.kind() == ContactKind.EMAIL)
            .map(values::token)
            .toList();
    List<Match> matches = customers.same(emails, values.documentToken(wanted.document()));
    if (!matches.isEmpty()) {
      throw CustomerRefused.looksLike(matches);
    }
  }

  private List<SealedContact> sealed(List<ContactValue> contacts) {
    Set<ContactKind> known = EnumSet.noneOf(ContactKind.class);
    return contacts.stream()
        .map(contact -> values.sealed(Uuid7.at(now()), contact, known.add(contact.kind())))
        .toList();
  }

  private String shown(CustomerRow customer, PrivateField field, UUID contact) {
    String value =
        switch (field) {
          case BIRTH_DATE -> Objects.toString(values.birthDate(customer), null);
          case DOCUMENT -> values.document(customer);
          case CONTACT -> {
            CustomerRow.Contact wanted = contact(customer, contact);
            yield wanted.value() == null ? null : values.contact(wanted).revealed();
          }
        };
    if (value == null) {
      throw unknown();
    }
    return value;
  }

  private CustomerRow toChange(UUID id) {
    CustomerRow customer = customers.customerToChange(id).orElseThrow(Customers::unknown);
    if (customer.state() == CustomerState.CLOSED) {
      throw new CustomerRefused(Reason.CLOSED);
    }
    return customer;
  }

  private static CustomerRow.Contact contact(CustomerRow customer, UUID contact) {
    return customer.contacts().stream()
        .filter(known -> known.id().equals(contact))
        .findFirst()
        .orElseThrow(Customers::unknown);
  }

  private CustomerView view(UUID id) {
    CustomerRow row = customers.customer(id).orElseThrow(Customers::unknown);
    return new CustomerView(
        row.id(),
        row.version(),
        row.kind(),
        row.name(),
        row.segment(),
        row.state(),
        row.parentId(),
        row.parentName(),
        veil(row.birthDate(), () -> values.birthDate(row)),
        veil(row.document(), () -> values.document(row)),
        row.contacts().stream().map(this::view).toList(),
        row.accounts(),
        row.createdAt(),
        row.closedAt(),
        row.erasedAt());
  }

  private CustomerView.Contact view(CustomerRow.Contact contact) {
    String shown =
        contact.value() == null
            ? null
            : values.ifReadable(() -> values.contact(contact).shown()).orElse(null);
    return new CustomerView.Contact(
        contact.id(),
        contact.kind(),
        shown,
        contact.value() != null && shown == null,
        contact.primary(),
        contact.verifiedAt());
  }

  private Veil veil(byte[] sealed, Supplier<Object> reading) {
    if (sealed == null) {
      return null;
    }
    return values.ifReadable(reading).isPresent() ? Veil.HIDDEN : Veil.UNREADABLE;
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }

  private static Change about(String action, UUID customer) {
    return Change.of(action, "customer", customer.toString());
  }

  private static Map<String, Object> entry(
      String name, CustomerSegment segment, UUID parentId, CustomerState state) {
    Map<String, Object> entry = new HashMap<>();
    entry.put("name", new Secret(name));
    entry.put("segment", segment.name());
    entry.put("parentId", Objects.toString(parentId, null));
    entry.put("state", state.name());
    return entry;
  }

  private static Map<String, Object> entry(CustomerRow.Contact contact) {
    return Map.of("contact", contact.id().toString(), "kind", contact.kind().name());
  }

  private static Secret secret(Object value) {
    return value == null ? null : new Secret(value.toString());
  }

  private static CustomerRefused unknown() {
    return new CustomerRefused(Reason.UNKNOWN);
  }
}
