package dev.chargeline.charging.application;

import dev.chargeline.charging.application.CapView.Cap;
import dev.chargeline.charging.application.CapView.Price;
import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Plan;
import dev.chargeline.charging.domain.Plan.PriceKind;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class Caps {

  public enum Channel {
    STAFF,
    SELF_CARE
  }

  public record Consent(String person, Channel channel, String textVersion) {}

  private final BalanceBook book;
  private final Periods periods;
  private final PeriodTable lines;
  private final Plans plans;
  private final Notices notices;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Audit audit;
  private final Clock clock;
  private final Counter lifted;
  private final String textNow;

  Caps(
      BalanceBook book,
      Periods periods,
      PeriodTable lines,
      Plans plans,
      Notices notices,
      JdbcClient database,
      TransactionTemplate transaction,
      Audit audit,
      Clock clock,
      MeterRegistry metrics,
      @Value("${chargeline.charging.cap-consent-text}") String textNow) {
    this.book = book;
    this.periods = periods;
    this.lines = lines;
    this.plans = plans;
    this.notices = notices;
    this.database = database;
    this.transaction = transaction;
    this.audit = audit;
    this.clock = clock;
    this.lifted = metrics.counter("cl.caps.lifted");
    this.textNow = textNow;
  }

  public CapView caps(UUID account, UUID customer) {
    return transaction.execute(
        status -> {
          Account found = own(book.look(account), customer);
          List<Bucket> caps = running(found);
          if (caps.isEmpty()) {
            found = own(book.lockAtOnce(account), customer);
            caps = made(found);
          }
          return view(found, caps);
        });
  }

  public CapView lift(UUID account, UUID customer, String code, Consent consent) {
    return transaction.execute(
        status -> {
          Account found = own(book.lockAtOnce(account), customer);
          Bucket cap =
              made(found).stream()
                  .filter(one -> code.equals(one.capCode()))
                  .findFirst()
                  .orElseThrow(() -> new ChargingRefused(Reason.CAP_UNKNOWN));
          if (cap.liftedAt() != null) {
            throw new ChargingRefused(Reason.CAP_ALREADY_LIFTED);
          }
          if (!textNow.equals(consent.textVersion())) {
            throw new ChargingRefused(Reason.CAP_TEXT_OUTDATED);
          }
          lift(found, cap, consent);
          return view(found, running(found));
        });
  }

  private void lift(Account account, Bucket cap, Consent consent) {
    Instant now = clock.instant();
    book.lift(cap.id(), now);
    database
        .sql(
            """
            insert into cap_consent
              (tenant_id, account_id, bucket_id, lifted_by, channel, text_version, at)
            values (?, ?, ?, ?, ?, ?, ?)
            """)
        .params(
            TenantContext.require(),
            account.id(),
            cap.id(),
            consent.person(),
            consent.channel().name(),
            consent.textVersion(),
            Timestamp.from(now))
        .update();
    audit.record(
        Change.of("cap.lift", "account", account.id().toString())
            .from(Map.of("code", cap.capCode(), "lifted", false))
            .to(
                Map.of(
                    "code", cap.capCode(),
                    "lifted", true,
                    "limit", cap.granted().toPlainString(),
                    "used", cap.used().toPlainString(),
                    "until", cap.validTo().toString(),
                    "channel", consent.channel().name(),
                    "textVersion", consent.textVersion())));
    notices.capLifted(account.id());
    UsageBook.afterCommit(lifted::increment);
  }

  private static Account own(Optional<Account> account, UUID customer) {
    return account
        .filter(found -> customer == null || customer.equals(found.customerId()))
        .orElseThrow(() -> new ChargingRefused(Reason.ACCOUNT_UNKNOWN));
  }

  private List<Bucket> made(Account locked) {
    List<Bucket> caps = running(locked);
    if (caps.isEmpty()) {
      periods.arrange(locked, false);
      caps = running(locked);
    }
    return caps;
  }

  private List<Bucket> running(Account account) {
    Instant now = clock.instant();
    return book.living(account, now).stream()
        .filter(bucket -> bucket.kind() == Bucket.Kind.CAP)
        .filter(bucket -> !bucket.validFrom().isAfter(now))
        .sorted(Comparator.comparing(Bucket::capCode))
        .toList();
  }

  private CapView view(Account account, List<Bucket> caps) {
    List<Price> prices = prices(account);
    return new CapView(
        account.id(),
        account.currency(),
        caps.stream()
            .map(
                cap ->
                    new Cap(
                        cap,
                        prices.stream()
                            .filter(price -> cap.ratingGroups().contains(price.ratingGroup()))
                            .toList()))
            .toList());
  }

  private List<Price> prices(Account account) {
    Instant now = clock.instant();
    List<UUID> versions =
        lines.lines(account.id()).stream()
            .flatMap(line -> line.items().stream())
            .filter(item -> item.isRunningAt(now))
            .map(Item::offeringVersionId)
            .distinct()
            .toList();
    Function<UUID, Optional<Plan>> found = plans.among(versions);
    return versions.stream()
        .map(found)
        .flatMap(Optional::stream)
        .flatMap(plan -> plan.prices().stream())
        .filter(price -> price.kind() == PriceKind.USAGE)
        .map(
            price ->
                new Price(
                    price.ratingGroup(),
                    price.unit(),
                    price.stepUnits(),
                    price.net(),
                    price.gross()))
        .distinct()
        .sorted(Comparator.comparing(Price::ratingGroup).thenComparing(Price::net))
        .toList();
  }
}
