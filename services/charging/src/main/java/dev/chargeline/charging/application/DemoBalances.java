package dev.chargeline.charging.application;

import dev.chargeline.charging.application.TopUps.Captured;
import dev.chargeline.charging.application.TopUps.Purpose;
import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.Movement;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.web.TenantDirectory;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@Profile("demo")
class DemoBalances {

  private static final Logger LOG = LoggerFactory.getLogger(DemoBalances.class);
  private static final Duration PAUSE = Duration.ofSeconds(2);
  private static final String OPERATOR = "larkfield";
  private static final String LINE = "+9995550101";
  private static final BigDecimal PAID_IN = new BigDecimal("17.00");
  private static final BigDecimal MONEY_LEFT = new BigDecimal("5.00");
  private static final BigDecimal BYTES_LEFT = BigDecimal.valueOf(25L << 20);

  private final TenantDirectory operators;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final BalanceBook book;
  private final TopUps topUps;
  private final Charges charges;
  private final Clock clock;

  DemoBalances(
      TenantDirectory operators,
      JdbcClient database,
      TransactionTemplate transaction,
      BalanceBook book,
      TopUps topUps,
      Charges charges,
      Clock clock) {
    this.operators = operators;
    this.database = database;
    this.transaction = transaction;
    this.book = book;
    this.topUps = topUps;
    this.charges = charges;
    this.clock = clock;
  }

  @EventListener(ApplicationReadyEvent.class)
  void open() {
    Thread.ofVirtual().name("demo-balances").start(this::fillWhenTheLineIsThere);
  }

  private void fillWhenTheLineIsThere() {
    try {
      while (!isFilled()) {
        Thread.sleep(PAUSE);
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  private boolean isFilled() {
    try {
      return operators
          .activeBySlug(OPERATOR)
          .map(id -> TenantContext.call(id, () -> transaction.execute(status -> fill())))
          .orElse(false);
    } catch (RuntimeException failed) {
      LOG.warn("The demo balances are tried again", failed);
      return false;
    }
  }

  private boolean fill() {
    UUID id =
        database
            .sql("select account_id from charged_subscription where msisdn = ? limit 1")
            .param(LINE)
            .query(UUID.class)
            .optional()
            .orElse(null);
    if (id == null) {
      return false;
    }
    Account account = book.lock(id).orElseThrow();
    Instant now = clock.instant();
    if (book.wallet(account, now).granted().signum() > 0) {
      return true;
    }
    topUps.credit(new Captured(Uuid7.at(now), id, Purpose.TOPUP, PAID_IN, account.currency()));
    Bucket wallet = book.wallet(account, now);
    Bucket data =
        book.living(account, now).stream()
            .filter(bucket -> bucket.unit() == Bucket.Unit.BYTE)
            .findFirst()
            .orElseThrow();
    String change = Uuid7.at(now).toString();
    BigDecimal tooMuch = MONEY_LEFT.subtract(wallet.free());
    book.post(
        List.of(
            Movement.granted(
                wallet.id(), Movement.Kind.MANUAL, tooMuch, Movement.RefType.REQUEST, change),
            new Movement(
                data.id(),
                Movement.Kind.SETTLE,
                BigDecimal.ZERO,
                data.free().subtract(BYTES_LEFT),
                BigDecimal.ZERO,
                Movement.RefType.RESERVATION,
                change)));
    charges.walletChanged(account, Uuid7.at(now), Charges.MoneyIn.MANUAL, change, tooMuch);
    return true;
  }
}
