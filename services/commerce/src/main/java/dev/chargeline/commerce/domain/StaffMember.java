package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.UserRefused.Reason;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public record StaffMember(Login login, boolean enabled, Set<String> roles) {

  public record Login(UUID id, String username, String firstName, String lastName) {}

  public record Change(String firstName, String lastName, Boolean enabled, Set<String> roles) {

    public Change {
      if (firstName == null && lastName == null && enabled == null && roles == null) {
        throw invalid("Give a name, the roles or whether the login is open.");
      }
      if (firstName != null) {
        name(firstName);
      }
      if (lastName != null) {
        name(lastName);
      }
      if (roles != null) {
        someOf(roles);
      }
    }

    public static Change ofAccess(Boolean enabled, Set<String> roles) {
      return new Change(null, null, enabled, roles);
    }

    public boolean touchesAccess() {
      return enabled != null || roles != null;
    }
  }

  private static final String ADMINISTRATOR = "tenant-admin";
  private static final int SHORTEST_USERNAME = 3;
  private static final int LONGEST_USERNAME = 40;
  private static final int LONGEST_NAME = 60;
  private static final Pattern USERNAME = Pattern.compile("[a-z0-9]+([.-][a-z0-9]+)*");
  private static final String NOT_IN_A_NAME =
      "\\x{0000}-\\x{001F}\\x{007F}-\\x{009F}\\x{2028}-\\x{202E}\\x{2066}-\\x{2069}\\x{D800}-\\x{DFFF}<>&\"$%!#?§;:,*~/\\\\|\\^=_+`\\[\\]{}()@0-9";
  private static final Pattern NAME =
      Pattern.compile("[^ " + NOT_IN_A_NAME + "-][^" + NOT_IN_A_NAME + "]*");

  public static StaffMember hire(
      String username, String firstName, String lastName, Set<String> roles) {
    if (username == null
        || username.length() < SHORTEST_USERNAME
        || username.length() > LONGEST_USERNAME
        || !USERNAME.matcher(username).matches()) {
      throw invalid(
          "A username has 3 to 40 small letters and digits, with single dots or hyphens between.");
    }
    return new StaffMember(
        new Login(null, username, name(firstName), name(lastName)), true, someOf(roles));
  }

  public StaffMember changed(Change to) {
    return new StaffMember(
        new Login(
            login.id(),
            login.username(),
            to.firstName() == null ? login.firstName() : to.firstName(),
            to.lastName() == null ? login.lastName() : to.lastName()),
        to.enabled() == null ? enabled : to.enabled(),
        to.roles() == null ? roles : to.roles());
  }

  public Change undoing(Change change) {
    return new Change(
        change.firstName() == null ? null : login.firstName(),
        change.lastName() == null ? null : login.lastName(),
        change.enabled() == null ? null : enabled,
        change.roles() == null ? null : roles);
  }

  public boolean administrates() {
    return enabled && roles.contains(ADMINISTRATOR);
  }

  private static String name(String name) {
    if (name == null
        || name.codePointCount(0, name.length()) > LONGEST_NAME
        || !NAME.matcher(name).matches()) {
      throw invalid("A first and a last name have 1 to 60 letters, no digits and no signs.");
    }
    return name;
  }

  private static Set<String> someOf(Set<String> roles) {
    if (roles == null || roles.isEmpty()) {
      throw invalid("Give at least one role.");
    }
    return roles;
  }

  private static UserRefused invalid(String message) {
    return new UserRefused(Reason.INVALID, message);
  }
}
