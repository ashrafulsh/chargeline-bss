package dev.chargeline.mediation.domain;

import java.util.UUID;

public final class MediationRefused extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public enum Reason {
    VALUE_MISSING("A value that is needed is missing."),
    SOURCE_UNKNOWN("There is no active source with this code."),
    FILE_ALREADY_RECEIVED("A file with the same content has been received before."),
    FILE_SEQUENCE_USED("Another file of this source has this number already."),
    FILE_TOO_LARGE("A file may have 64 MiB at most."),
    FILE_EMPTY("The file is empty."),
    STORAGE_FULL("The file cannot be stored now. Try again later."),
    FILE_UNKNOWN("There is no such file."),
    BATCH_SIZE("Send 1 to 1,000 records at once."),
    BATCH_TEXT("A field is longer than 200 characters or has a control character."),
    SUSPENSE_UNKNOWN("There is no such record in suspense."),
    CHOICE_INVALID("Name 1 to 10,000 records or one reason, not both."),
    FIX_INVALID("A fix needs named records and an identifier or a rating group that can be read."),
    NOTE_INVALID("Say why in 1 to 500 characters."),
    NOTHING_CHOSEN("None of these records is open."),
    REQUEST_UNKNOWN("There is no such request."),
    REQUEST_DECIDED("This request has been decided already."),
    FOUR_EYES("Another person has to decide about this request.");

    private final String words;

    Reason(String words) {
      this.words = words;
    }
  }

  private final Reason reason;
  private final transient UUID file;

  public MediationRefused(Reason reason) {
    this(reason, null);
  }

  public MediationRefused(Reason reason, UUID file) {
    super(reason.words);
    this.reason = reason;
    this.file = file;
  }

  public Reason reason() {
    return reason;
  }

  public UUID file() {
    return file;
  }
}
