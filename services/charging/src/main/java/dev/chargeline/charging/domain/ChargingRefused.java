package dev.chargeline.charging.domain;

public final class ChargingRefused extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public enum Reason {
    VALUE_MISSING("A required value is missing."),
    ACCOUNT_UNKNOWN("There is no such account."),
    SESSION_UNKNOWN("There is no such session."),
    CAP_UNKNOWN("This account has no such spending cap now."),
    CAP_ALREADY_LIFTED("This spending cap is lifted already for the running period."),
    CAP_TEXT_OUTDATED("The words that were agreed to have changed. Read the new ones first."),
    BUCKET_UNKNOWN("This account has no such balance."),
    BUCKET_ENDED("This balance has ended while the request waited."),
    BUCKET_NOT_CHANGEABLE("A limit is not changed by hand."),
    AMOUNT_UNREADABLE("Write the amount as digits, with a point before the part of a unit."),
    AMOUNT_NOT_FITTING("The amount is zero, too large or finer than this balance can hold."),
    NOTE_INVALID("Say why in 1 to 500 characters."),
    BALANCE_TOO_LOW("The balance would go below zero."),
    CHANGE_UNKNOWN("There is no such request."),
    CHANGE_DECIDED("This request has been decided already."),
    FOUR_EYES("Another person has to decide about this request."),
    WALLET_INSUFFICIENT("The wallet has less than the price."),
    PURCHASE_CANCELLED("This purchase was cancelled and is not made again."),
    PURCHASE_NOT_POSSIBLE("This is no purchase from the wallet of this account."),
    CHARGE_UNKNOWN("There is no such charge."),
    CHARGE_NOT_USAGE("Only a charge for usage is taken back this way."),
    CHARGE_REVERSED("This charge has been taken back already."),
    SESSION_OPEN("A session with this usage is still open. Try again when it has ended."),
    OFFER_UNKNOWN("There is no such version of an offer."),
    PRICE_MISSING("The offer has no price for some of this usage."),
    RERATING_UNKNOWN("There is no such job."),
    RERATING_NOT_WAITING("This job does not wait for an approval."),
    RERATING_SCOPE("Name either 1 to 100 accounts or one version of an offer."),
    RERATING_DAYS("The first day is more than 90 days ago."),
    NOT_ARRIVED("The account or the offer is not known here yet.");

    private final String words;

    Reason(String words) {
      this.words = words;
    }
  }

  private final Reason reason;

  public ChargingRefused(Reason reason) {
    super(reason.words);
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}
