package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.StaffMember;
import dev.chargeline.commerce.domain.UserRefused;
import dev.chargeline.commerce.domain.UserRefused.Reason;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;

@Service
public class StaffList {

  public record Hired(UUID id, String password) {}

  private static final String SUBJECT = "user";
  private static final int LARGEST_PAGE = 100;
  private static final int FARTHEST = 1_000_000;
  private static final Duration LONGEST_CREATION = Duration.ofMinutes(1);
  private static final int PASSWORD_LENGTH = 20;
  private static final String PASSWORD_LETTERS =
      "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";

  private final StaffLogins logins;
  private final Audit audit;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();

  StaffList(StaffLogins logins, Audit audit, Clock clock) {
    this.logins = logins;
    this.audit = audit;
    this.clock = clock;
  }

  public StaffLogins.Page page(int first, int size) {
    if (size < 1 || size > LARGEST_PAGE || first < 0 || first > FARTHEST) {
      throw new UserRefused(Reason.INVALID, "A page has 1 to 100 logins and starts at 0 or later.");
    }
    return logins.page(TenantContext.require(), first, size);
  }

  public StaffMember read(UUID id) {
    return logins
        .find(TenantContext.require(), id)
        .orElseThrow(() -> new UserRefused(Reason.UNKNOWN, "There is no such login."));
  }

  public Hired hire(UUID caller, StaffMember member) {
    requireOpenAdministrator(caller);
    String password = password();
    UUID id =
        recorded(
            Change.of("user.create", SUBJECT, member.login().username()).to(values(member)),
            () -> createWithRoles(member, password));
    return new Hired(id, password);
  }

  public StaffMember change(
      UUID caller, UUID id, Consumer<StaffMember> expected, StaffMember.Change change) {
    requireOpenAdministrator(caller);
    StaffMember before = read(id);
    expected.accept(before);
    StaffMember after = before.changed(change);
    boolean administratorLeaves = before.administrates() && !after.administrates();
    if (administratorLeaves) {
      requireAnotherAdministrator(id);
    }
    return recorded(
        Change.of("user.change", SUBJECT, before.login().username())
            .from(values(before))
            .to(values(after)),
        () -> {
          logins.apply(id, change);
          if (administratorLeaves) {
            keepOneAdministrator(before, change);
          }
          return after;
        });
  }

  private void keepOneAdministrator(StaffMember before, StaffMember.Change change) {
    UUID id = before.login().id();
    try {
      requireAnotherAdministrator(id);
    } catch (UserRefused bothLeftAtOnce) {
      logins.apply(id, before.undoing(change));
      throw bothLeftAtOnce;
    }
  }

  private <T> T recorded(Change change, Supplier<T> work) {
    audit.recordAlone(change);
    try {
      return work.get();
    } catch (RuntimeException failed) {
      try {
        audit.recordAlone(
            Change.of(change.action() + ".failed", change.subjectType(), change.subjectId()));
      } catch (RuntimeException alsoFailed) {
        failed.addSuppressed(alsoFailed);
      }
      throw failed;
    }
  }

  private static Map<String, Object> values(StaffMember member) {
    return Map.of(
        "firstName", member.login().firstName(),
        "lastName", member.login().lastName(),
        "enabled", member.enabled(),
        "roles", member.roles().stream().sorted().toList());
  }

  private UUID createWithRoles(StaffMember member, String password) {
    UUID id = create(member, password);
    try {
      logins.apply(id, StaffMember.Change.ofAccess(null, member.roles()));
    } catch (RuntimeException failed) {
      takeBack(id, failed);
      throw failed;
    }
    return id;
  }

  private UUID create(StaffMember member, String password) {
    UUID tenant = TenantContext.require();
    try {
      return logins.create(tenant, member, password);
    } catch (UserRefused refused) {
      Instant longAgo = clock.instant().minus(LONGEST_CREATION);
      if (refused.reason() != Reason.NAME_TAKEN
          || !logins.removeUnfinished(tenant, member.login().username(), longAgo)) {
        throw refused;
      }
      return logins.create(tenant, member, password);
    }
  }

  private void requireOpenAdministrator(UUID caller) {
    if (logins.find(TenantContext.require(), caller).filter(StaffMember::administrates).isEmpty()) {
      throw new UserRefused(
          Reason.CALLER_LEFT, "Your own login may not manage users any more. Nothing was changed.");
    }
  }

  private void requireAnotherAdministrator(UUID besides) {
    if (!logins.hasOpenAdministrator(TenantContext.require(), besides)) {
      throw new UserRefused(
          Reason.LAST_ADMIN, "This is the last login that can manage users. Give the role first.");
    }
  }

  private void takeBack(UUID id, RuntimeException failed) {
    try {
      logins.delete(id);
    } catch (RuntimeException alsoFailed) {
      failed.addSuppressed(alsoFailed);
    }
  }

  private String password() {
    return random
        .ints(PASSWORD_LENGTH, 0, PASSWORD_LETTERS.length())
        .map(PASSWORD_LETTERS::charAt)
        .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
        .toString();
  }
}
