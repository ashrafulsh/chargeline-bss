package dev.chargeline.charging.adapter;

import org.springframework.http.HttpStatus;

final class NchfRefused extends RuntimeException {

  private static final long serialVersionUID = 1L;

  enum Cause {
    CHARGING_FAILED(HttpStatus.BAD_REQUEST, "The report is incomplete or contradicts itself."),
    USER_UNKNOWN(HttpStatus.NOT_FOUND, "There is no line with this subscriber identifier."),
    TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "A report has at most 64 KiB.");

    private final HttpStatus status;
    private final String words;

    Cause(HttpStatus status, String words) {
      this.status = status;
      this.words = words;
    }

    HttpStatus status() {
      return status;
    }
  }

  private final Cause cause;

  NchfRefused(Cause cause) {
    super(cause.words);
    this.cause = cause;
  }

  Cause why() {
    return cause;
  }
}
