package dev.chargeline.commerce.domain;

public final class NoticeRefused extends RuntimeException {

  private final String code;

  NoticeRefused(String code, String reason) {
    super(reason);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
