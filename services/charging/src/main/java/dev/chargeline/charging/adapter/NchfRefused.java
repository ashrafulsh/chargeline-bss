package dev.chargeline.charging.adapter;

import org.springframework.http.HttpStatus;

final class NchfRefused extends RuntimeException {

  private static final long serialVersionUID = 1L;

  enum Cause {
    CHARGING_FAILED(HttpStatus.BAD_REQUEST, "The report is incomplete or contradicts itself."),
    END_USER_REQUEST_REJECTED(HttpStatus.FORBIDDEN, "This line is suspended or restricted."),
    QUOTA_LIMIT_REACHED(HttpStatus.FORBIDDEN, "There is no quota left for this line."),
    USER_UNKNOWN(HttpStatus.NOT_FOUND, "There is no line with this subscriber identifier."),
    RESOURCE_URI_STRUCTURE_NOT_FOUND(HttpStatus.NOT_FOUND, "There is no session with this id."),
    NF_SERVICE_CONGESTION_RISK(
        HttpStatus.TOO_MANY_REQUESTS, "This account is busy. Send the report again."),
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
