package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.chargeline.commerce.domain.LineRefused.Reason;
import org.junit.jupiter.api.Test;

class SuspensionReasonsTest {

  private final Subscription active = Lines.in(SubscriptionState.ACTIVE);

  @Test
  void aPaidBillDoesNotLiftAFraudBlock() {
    Subscription blocked =
        active
            .suspend(SuspensionReason.DUNNING)
            .after()
            .suspend(SuspensionReason.FRAUD)
            .after()
            .resume(SuspensionReason.DUNNING)
            .after();

    assertThat(blocked.state()).isEqualTo(SubscriptionState.SUSPENDED);
    assertThat(blocked.reasons()).containsExactly(SuspensionReason.FRAUD);

    Subscription free = blocked.resume(SuspensionReason.FRAUD).after();
    assertThat(free.state()).isEqualTo(SubscriptionState.ACTIVE);
    assertThat(free.reasons()).isEmpty();
  }

  @Test
  void aReasonIsSetOnceAndLiftedOnce() {
    Subscription paused = active.suspend(SuspensionReason.CUSTOMER).after();

    assertThat(refusal(() -> paused.suspend(SuspensionReason.CUSTOMER)))
        .isEqualTo(Reason.REASON_SET);
    assertThat(refusal(() -> paused.resume(SuspensionReason.FRAUD)))
        .isEqualTo(Reason.REASON_NOT_SET);
  }

  @Test
  void aReasonThatComesOrGoesWhileALineEndsDecidesWhatAWithdrawalLeadsTo() {
    Subscription ending = active.terminate(Lines.CUT).after();

    Subscription blocked = ending.suspend(SuspensionReason.FRAUD).after();
    assertThat(blocked.state()).isEqualTo(SubscriptionState.PENDING_TERMINATE);
    assertThat(blocked.withdraw(Lines.NOW).after().state()).isEqualTo(SubscriptionState.SUSPENDED);

    Subscription free = blocked.resume(SuspensionReason.FRAUD).after();
    assertThat(free.state()).isEqualTo(SubscriptionState.PENDING_TERMINATE);
    assertThat(free.withdraw(Lines.NOW).after().state()).isEqualTo(SubscriptionState.ACTIVE);
  }

  private static Reason refusal(Runnable work) {
    return catchThrowableOfType(LineRefused.class, work::run).reason();
  }
}
