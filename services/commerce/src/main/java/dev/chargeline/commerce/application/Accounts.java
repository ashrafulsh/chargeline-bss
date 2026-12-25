package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.AccountKind;
import dev.chargeline.commerce.domain.AccountState;
import dev.chargeline.commerce.domain.AccountTerms;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.CustomerRefused;
import dev.chargeline.commerce.domain.CustomerRefused.Reason;
import dev.chargeline.commerce.domain.CustomerRules;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.CustomerState;
import dev.chargeline.commerce.domain.CycleDay;
import dev.chargeline.commerce.domain.OfferVersion;
import dev.chargeline.commerce.domain.Risk;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import dev.chargeline.platform.messaging.EventTopic;
import dev.chargeline.platform.messaging.Outbox;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Service
public class Accounts {

  public record Wanted(
      AccountKind kind,
      int cycleDay,
      Integer paymentTermsDays,
      BigDecimal creditLimit,
      CustomerSegment segment,
      Risk risk) {

    AccountTerms forA(CustomerSegment customer) {
      return AccountTerms.of(
          kind,
          cycleDay,
          paymentTermsDays,
          creditLimit,
          segment == null ? customer : segment,
          risk);
    }
  }

  public record Changes(
      Integer cycleDay,
      Integer paymentTermsDays,
      BigDecimal creditLimit,
      CustomerSegment segment,
      Risk risk,
      AccountState state) {}

  public static final EventTopic TOPIC =
      EventTopic.kept("commerce.account.v1", Duration.ofDays(30));

  private final AccountTable accounts;
  private final CustomerTable customers;
  private final PrivateValues values;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Outbox outbox;
  private final Clock clock;

  Accounts(
      AccountTable accounts,
      CustomerTable customers,
      PrivateValues values,
      TransactionTemplate transaction,
      Audit audit,
      Outbox outbox,
      Clock clock) {
    this.accounts = accounts;
    this.customers = customers;
    this.values = values;
    this.transaction = transaction;
    this.audit = audit;
    this.outbox = outbox;
    this.clock = clock;
  }

  public BillingAccount account(UUID id) {
    return transaction.execute(status -> accounts.account(id).orElseThrow(Accounts::unknown));
  }

  public BillingAccount open(UUID customer, Wanted wanted, Runnable mayRaise) {
    return transaction.execute(
        status -> {
          CustomerRow owner = customers.customerToChange(customer).orElseThrow(Accounts::unknown);
          if (owner.state() == CustomerState.CLOSED) {
            throw new CustomerRefused(Reason.CLOSED);
          }
          AccountTerms terms = wanted.forA(owner.segment());
          CustomerRules rules = rules();
          rules.account(terms, "");
          rules.tooManyAccounts(owner.accounts().size());
          if (terms.kind() == AccountKind.POSTPAID) {
            rules.postpaidNeedsAnAdult(owner.kind(), values.birthDate(owner));
          }
          rules.finish();
          if (terms.raisesTheUsualLimit()) {
            mayRaise.run();
          }
          return told(inserted(customer, terms));
        });
  }

  public BillingAccount change(UUID id, long version, Changes changes, Runnable mayRaise) {
    return transaction.execute(
        status -> {
          BillingAccount before = accounts.accountToChange(id).orElseThrow(Accounts::unknown);
          AccountTerms terms = changed(before.terms(), changes);
          CustomerRules rules = rules();
          rules.account(terms, "");
          rules.finish();
          if (before.state() == AccountState.CLOSED) {
            throw new CustomerRefused(Reason.ACCOUNT_CLOSED);
          }
          if (before.version() != version) {
            throw new CustomerRefused(Reason.CHANGED);
          }
          if (terms.raisesTheLimitOf(before.terms())) {
            mayRaise.run();
          }
          AccountState state = changes.state() == null ? before.state() : changes.state();
          if (state == AccountState.CLOSED && before.state() != AccountState.FINAL_BILLING) {
            throw new CustomerRefused(Reason.ACCOUNT_NOT_SETTLED);
          }
          if (state != before.state()) {
            refuseWhileThereAreLines(id, state);
          }
          Instant now = now();
          CycleDay cycle = before.cycle(now);
          if (changes.cycleDay() != null) {
            cycle = cycle.changedTo(changes.cycleDay(), before.today(now));
          }
          return changed(before, terms, cycle, state, now);
        });
  }

  public List<JsonNode> export(UUID after, int size) {
    Instant now = now();
    return transaction.execute(
        status ->
            accounts.page(after, size).stream()
                .map(account -> AccountEvent.facts(account, now))
                .toList());
  }

  BillingAccount settle(BillingAccount locked, AccountState state, Instant now) {
    return locked.state() == state
        ? locked
        : changed(locked, locked.terms(), locked.cycle(now), state, now);
  }

  private void refuseWhileThereAreLines(UUID id, AccountState wanted) {
    AccountTable.Lines lines = accounts.lines(id);
    if (wanted == AccountState.FINAL_BILLING && lines.living()) {
      throw new CustomerRefused(Reason.ACCOUNT_HAS_LINE);
    }
    if (wanted == AccountState.CLOSED && lines.everActive()) {
      throw new CustomerRefused(Reason.ACCOUNT_NOT_SETTLED);
    }
  }

  private BillingAccount changed(
      BillingAccount before, AccountTerms terms, CycleDay cycle, AccountState state, Instant now) {
    accounts.save(before.id(), terms, cycle, state, now);
    BillingAccount after = accounts.account(before.id()).orElseThrow(Accounts::unknown);
    audit.record(
        Change.of("account.change", "account", after.number())
            .from(values(before, now))
            .to(values(after, now)));
    outbox.publish(TOPIC, List.of(AccountEvent.changed(after, now)));
    return after;
  }

  BillingAccount inserted(UUID customer, AccountTerms terms) {
    Instant now = now();
    UUID id = Uuid7.at(now);
    accounts.insert(id, customer, terms, now);
    return accounts.account(id).orElseThrow(Accounts::unknown);
  }

  BillingAccount told(BillingAccount opened) {
    Instant now = now();
    audit.record(Change.of("account.open", "account", opened.number()).to(values(opened, now)));
    outbox.publish(TOPIC, List.of(AccountEvent.created(opened, now)));
    return opened;
  }

  void tellTheNewName(UUID customer) {
    Instant now = now();
    outbox.publish(
        TOPIC,
        accounts.renamed(customer).stream()
            .map(account -> AccountEvent.changed(account, now))
            .toList());
  }

  CustomerRules rules() {
    AccountTable.Operator operator = accounts.operator();
    return new CustomerRules(
        LocalDate.ofInstant(clock.instant(), ZoneId.of(operator.zone())),
        OfferVersion.digitsOf(operator.currency()));
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }

  private static AccountTerms changed(AccountTerms before, Changes changes) {
    return new AccountTerms(
        before.kind(),
        changes.cycleDay() == null ? before.cycleDay() : changes.cycleDay(),
        changes.paymentTermsDays() == null ? before.paymentTermsDays() : changes.paymentTermsDays(),
        changes.creditLimit() == null ? before.creditLimit() : changes.creditLimit(),
        changes.segment() == null ? before.segment() : changes.segment(),
        changes.risk() == null ? before.risk() : changes.risk());
  }

  private static Map<String, Object> values(BillingAccount account, Instant now) {
    CycleDay cycle = account.cycle(now);
    Map<String, Object> values = new HashMap<>();
    values.put("customerId", account.customerId().toString());
    values.put("kind", account.kind().name());
    values.put("cycleDay", cycle.day());
    values.put("nextCycleDay", cycle.next());
    values.put("nextCycleFrom", cycle.nextFrom() == null ? null : cycle.nextFrom().toString());
    values.put("paymentTermsDays", account.paymentTermsDays());
    values.put(
        "creditLimit",
        account.creditLimit() == null ? null : account.creditLimit().toPlainString());
    values.put("segment", account.segment().name());
    values.put("risk", account.risk().name());
    values.put("state", account.state().name());
    return values;
  }

  private static CustomerRefused unknown() {
    return new CustomerRefused(Reason.UNKNOWN);
  }
}
