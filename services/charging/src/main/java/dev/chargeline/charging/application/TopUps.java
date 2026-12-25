package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Movement;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.messaging.MessageRefused;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class TopUps {

  public enum Purpose {
    INVOICE,
    TOPUP,
    ACCOUNT
  }

  public record Captured(
      UUID paymentId, UUID accountId, Purpose purpose, BigDecimal amount, String currency) {}

  private final BalanceBook book;
  private final Periods periods;
  private final Charges charges;
  private final Clock clock;

  TopUps(BalanceBook book, Periods periods, Charges charges, Clock clock) {
    this.book = book;
    this.periods = periods;
    this.charges = charges;
    this.clock = clock;
  }

  public void credit(Captured payment) {
    if (payment.purpose() == null) {
      throw new MessageRefused("This payment has no purpose.");
    }
    if (payment.purpose() != Purpose.TOPUP) {
      return;
    }
    Account account =
        book.lock(payment.accountId())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "account " + payment.accountId() + " is not known here yet"));
    if (!account.isPrepaid()
        || !account.currency().equals(payment.currency())
        || payment.amount().signum() <= 0
        || payment.amount().stripTrailingZeros().scale() > account.digits()) {
      throw new MessageRefused("This payment does not fit the wallet of its account.");
    }
    Instant now = clock.instant();
    String payer = payment.paymentId().toString();
    int moved =
        book.post(
            List.of(
                Movement.granted(
                    book.wallet(account, now).id(),
                    Movement.Kind.TOPUP,
                    payment.amount(),
                    Movement.RefType.PAYMENT,
                    payer)));
    if (moved > 0) {
      charges.walletChanged(account, Uuid7.at(now), Charges.MoneyIn.TOPUP, payer, payment.amount());
      periods.arrange(account, true);
    }
  }
}
