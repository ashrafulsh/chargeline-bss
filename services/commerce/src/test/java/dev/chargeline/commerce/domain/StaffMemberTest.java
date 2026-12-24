package dev.chargeline.commerce.domain;

import static dev.chargeline.commerce.domain.StaffMember.Change.ofAccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.commerce.domain.StaffMember.Change;
import dev.chargeline.commerce.domain.UserRefused.Reason;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class StaffMemberTest {

  private static final Set<String> AGENT = Set.of("agent");

  @Test
  void undoingAChangeBringsBackOnlyWhatItTouched() {
    StaffMember mara = StaffMember.hire("mara", "Mara", "Voss", AGENT);
    Change all = new Change("Mia", "Vale", false, Set.of("supervisor"));

    assertThat(mara.changed(all).changed(mara.undoing(all))).isEqualTo(mara);
    assertThat(mara.undoing(new Change("Mia", null, null, null)))
        .isEqualTo(new Change("Mara", null, null, null));
    assertThat(mara.undoing(ofAccess(false, null))).isEqualTo(ofAccess(true, null));
  }

  @Test
  void rolesAndTheOpenLoginAreAccessAndNamesAreNot() {
    assertThat(ofAccess(true, null).touchesAccess()).isTrue();
    assertThat(ofAccess(null, AGENT).touchesAccess()).isTrue();
    assertThat(new Change("Mia", "Vale", null, null).touchesAccess()).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"abc", "a.b", "mara.agent", "m-1.x", "0123456789012345678901234567890123456789"})
  void usernameInSmallLettersIsKept(String username) {
    StaffMember hired = StaffMember.hire(username, "Mara", "Voss", AGENT);

    assertThat(hired.login().username()).isEqualTo(username);
    assertThat(hired.enabled()).isTrue();
    assertThat(hired.roles()).isEqualTo(AGENT);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        "ab",
        "Abc",
        "a..b",
        ".abc",
        "abc-",
        "a b c",
        "abc\n",
        "аbc",
        "01234567890123456789012345678901234567890"
      })
  void otherUsernamesAreRefused(String username) {
    refused(() -> StaffMember.hire(username, "Mara", "Voss", AGENT));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"A", "Zoë", "O'Hara", "O’Hara", "Anna-Lena", "J. R.", "'t Hooft", "রহিম", "李"})
  void namesOfPeopleAreKept(String name) {
    StaffMember hired = StaffMember.hire("mara", name, name, AGENT);

    assertThat(hired.login().firstName()).isEqualTo(name);
    assertThat(hired.login().lastName()).isEqualTo(name);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {"", " ", " A", "-A", "A<b", "A\nB", "R2", "a@b", "a\u202eb", "a[b", "a\\b", "a^b"})
  void otherNamesAreRefused(String name) {
    refused(() -> StaffMember.hire("mara", name, "Voss", AGENT));
    refused(() -> StaffMember.hire("mara", "Mara", name, AGENT));
  }

  @Test
  void nameHasAtMostSixtyCharacters() {
    assertThat(StaffMember.hire("mara", "a".repeat(60), "Voss", AGENT)).isNotNull();
    refused(() -> StaffMember.hire("mara", "a".repeat(61), "Voss", AGENT));
  }

  @Test
  void everybodyHasARole() {
    refused(() -> StaffMember.hire("mara", "Mara", "Voss", null));
    refused(() -> StaffMember.hire("mara", "Mara", "Voss", Set.of()));
    refused(() -> ofAccess(true, Set.of()));
    refused(() -> ofAccess(null, null));
  }

  @Test
  void whatIsNotNamedStaysAsItWas() {
    StaffMember member = StaffMember.hire("mara", "Mara", "Voss", AGENT);

    assertThat(member.changed(ofAccess(false, null)))
        .isEqualTo(new StaffMember(member.login(), false, AGENT));
    assertThat(member.changed(ofAccess(null, Set.of("auditor"))))
        .isEqualTo(new StaffMember(member.login(), true, Set.of("auditor")));
  }

  @Test
  void onlyAnOpenLoginAdministrates() {
    StaffMember admin = StaffMember.hire("ada", "Ada", "Larkin", Set.of("tenant-admin", "agent"));

    assertThat(admin.administrates()).isTrue();
    assertThat(admin.changed(ofAccess(false, null)).administrates()).isFalse();
    assertThat(admin.changed(ofAccess(null, AGENT)).administrates()).isFalse();
  }

  private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            UserRefused.class, refusal -> assertThat(refusal.reason()).isEqualTo(Reason.INVALID));
  }

  @Test
  void aNameIsCheckedWhenItChangesToo() {
    StaffMember member = StaffMember.hire("ada", "Ada", "Larkin", AGENT);

    StaffMember renamed = member.changed(new StaffMember.Change("Zo\u00eb", "O'Hara", null, null));

    assertThat(renamed.login()).isEqualTo(new StaffMember.Login(null, "ada", "Zo\u00eb", "O'Hara"));
    assertThat(renamed.roles()).isEqualTo(AGENT);
    assertThat(renamed.enabled()).isTrue();
    refused(() -> new StaffMember.Change("", null, null, null));
    refused(() -> new StaffMember.Change(null, "a\ud800b", null, null));
    refused(() -> new StaffMember.Change(null, "a\nb", null, null));
  }
}
