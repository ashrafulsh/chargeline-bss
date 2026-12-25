package dev.chargeline.charging.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Verdict(
    Result result,
    UUID session,
    Instant at,
    long sequence,
    boolean prepaid,
    List<GroupResult> groups) {

  public enum Result {
    OPENED(201),
    UPDATED(200),
    RELEASED(204),
    INCOMPLETE(400),
    REJECTED(403),
    NO_QUOTA(403),
    LINE_UNKNOWN(404),
    SESSION_UNKNOWN(404);

    private final int status;

    Result(int status) {
      this.status = status;
    }

    public int status() {
      return status;
    }
  }

  public enum Code {
    SUCCESS,
    END_USER_SERVICE_DENIED,
    QUOTA_MANAGEMENT_NOT_APPLICABLE,
    QUOTA_LIMIT_REACHED,
    RATING_FAILED
  }

  public record GroupResult(int ratingGroup, Code code, Quota quota) {}

  public record Quota(
      long units, long threshold, int validitySeconds, boolean last, String redirectTo) {}

  public static Verdict refused(Result result, Instant at, long sequence) {
    return new Verdict(result, null, at, sequence, false, List.of());
  }
}
