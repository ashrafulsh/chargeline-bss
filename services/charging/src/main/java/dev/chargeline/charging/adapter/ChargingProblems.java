package dev.chargeline.charging.adapter;

import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.platform.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(
    assignableTypes = {
      BalanceController.class,
      SessionController.class,
      PurchaseController.class,
      CapController.class,
      UsageController.class
    })
class ChargingProblems {

  @ExceptionHandler
  ProblemDetail refused(ChargingRefused refused) {
    return switch (refused.reason()) {
      case VALUE_MISSING -> of(HttpStatus.BAD_REQUEST, "value-missing", refused);
      case ACCOUNT_UNKNOWN -> of(HttpStatus.NOT_FOUND, "account.unknown", refused);
      case SESSION_UNKNOWN -> of(HttpStatus.NOT_FOUND, "session.unknown", refused);
      case CAP_UNKNOWN -> of(HttpStatus.NOT_FOUND, "cap.unknown", refused);
      case CAP_ALREADY_LIFTED -> of(HttpStatus.CONFLICT, "cap.already-lifted", refused);
      case CAP_TEXT_OUTDATED -> of(HttpStatus.CONFLICT, "cap.text-outdated", refused);
      case BUCKET_UNKNOWN -> of(HttpStatus.NOT_FOUND, "bucket.unknown", refused);
      case CHANGE_UNKNOWN -> of(HttpStatus.NOT_FOUND, "balance-change.unknown", refused);
      case BUCKET_ENDED -> of(HttpStatus.CONFLICT, "bucket.ended", refused);
      case BUCKET_NOT_CHANGEABLE -> of(HttpStatus.CONFLICT, "bucket.not-changeable", refused);
      case BALANCE_TOO_LOW -> of(HttpStatus.CONFLICT, "balance.too-low", refused);
      case CHANGE_DECIDED -> of(HttpStatus.CONFLICT, "balance-change.decided", refused);
      case FOUR_EYES -> of(HttpStatus.CONFLICT, "four-eyes", refused);
      case AMOUNT_UNREADABLE -> of(HttpStatus.BAD_REQUEST, "amount-invalid", refused);
      case AMOUNT_NOT_FITTING -> of(HttpStatus.UNPROCESSABLE_CONTENT, "amount-invalid", refused);
      case NOTE_INVALID -> of(HttpStatus.UNPROCESSABLE_CONTENT, "note-invalid", refused);
      case WALLET_INSUFFICIENT -> of(HttpStatus.CONFLICT, "wallet.insufficient", refused);
      case PURCHASE_CANCELLED -> of(HttpStatus.CONFLICT, "purchase.cancelled", refused);
      case PURCHASE_NOT_POSSIBLE -> of(HttpStatus.CONFLICT, "purchase.not-possible", refused);
      case CHARGE_UNKNOWN -> of(HttpStatus.NOT_FOUND, "charge.unknown", refused);
      case CHARGE_NOT_USAGE -> of(HttpStatus.CONFLICT, "charge.not-usage", refused);
      case CHARGE_REVERSED -> of(HttpStatus.CONFLICT, "charge.reversed", refused);
      case SESSION_OPEN -> of(HttpStatus.CONFLICT, "session.open", refused);
      case OFFER_UNKNOWN -> of(HttpStatus.NOT_FOUND, "offer.unknown", refused);
      case PRICE_MISSING -> of(HttpStatus.UNPROCESSABLE_CONTENT, "price.missing", refused);
      case RERATING_UNKNOWN -> of(HttpStatus.NOT_FOUND, "rerating.unknown", refused);
      case RERATING_NOT_WAITING -> of(HttpStatus.CONFLICT, "rerating.not-waiting", refused);
      case RERATING_SCOPE -> of(HttpStatus.UNPROCESSABLE_CONTENT, "rerating.scope", refused);
      case RERATING_DAYS -> of(HttpStatus.UNPROCESSABLE_CONTENT, "rerating.days", refused);
      case NOT_ARRIVED -> of(HttpStatus.SERVICE_UNAVAILABLE, "not-arrived-yet", refused);
    };
  }

  static <T> T given(T value) {
    if (value == null) {
      throw new ChargingRefused(Reason.VALUE_MISSING);
    }
    return value;
  }

  private static ProblemDetail of(HttpStatus status, String code, ChargingRefused refused) {
    return Problems.of(status, code, refused.getMessage());
  }
}
