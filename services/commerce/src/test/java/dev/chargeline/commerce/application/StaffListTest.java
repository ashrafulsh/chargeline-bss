package dev.chargeline.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.chargeline.commerce.domain.StaffMember;
import dev.chargeline.commerce.domain.UserRefused;
import dev.chargeline.commerce.domain.UserRefused.Reason;
import dev.chargeline.platform.core.TenantContext;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;

class StaffListTest {

  private static final UUID TENANT = UUID.fromString("0197a000-0000-7000-8000-00000000000a");
  private static final UUID ID = UUID.fromString("0197a000-0000-7000-8000-0000000000aa");
  private static final StaffMember ADMIN =
      new StaffMember(
          new StaffMember.Login(ID, "ada", "Ada", "Larkin"), true, Set.of("tenant-admin"));

  private final StaffLogins logins = mock();
  private final StaffList staff = new StaffList(logins);

  @Test
  void loginThatGotNoRolesIsTakenBack() {
    IllegalStateException outage = new IllegalStateException("away");
    when(logins.create(eq(TENANT), eq(ADMIN), anyString())).thenReturn(ID);
    doThrow(outage).when(logins).apply(ID, ADMIN);

    assertThatThrownBy(() -> TenantContext.call(TENANT, () -> staff.hire(ADMIN))).isSameAs(outage);

    verify(logins).delete(ID);
  }

  @Test
  void firstFailureIsNamedWhenTheLoginCannotBeTakenBackEither() {
    IllegalStateException outage = new IllegalStateException("away");
    IllegalStateException stillAway = new IllegalStateException("still away");
    when(logins.create(eq(TENANT), eq(ADMIN), anyString())).thenReturn(ID);
    doThrow(outage).when(logins).apply(ID, ADMIN);
    doThrow(stillAway).when(logins).delete(ID);

    assertThatThrownBy(() -> TenantContext.call(TENANT, () -> staff.hire(ADMIN)))
        .isSameAs(outage)
        .hasSuppressedException(stillAway);
  }

  @Test
  void everyPasswordIsNew() {
    when(logins.create(eq(TENANT), eq(ADMIN), anyString())).thenReturn(ID);

    StaffList.Hired one = TenantContext.call(TENANT, () -> staff.hire(ADMIN));
    StaffList.Hired two = TenantContext.call(TENANT, () -> staff.hire(ADMIN));

    assertThat(one.password()).hasSize(20).isNotEqualTo(two.password());
    verify(logins).create(TENANT, ADMIN, one.password());
  }

  @Test
  void twoAdministratorsWhoLeaveAtTheSameTimeBothStay() {
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));
    when(logins.hasOpenAdministrator(TENANT, ID)).thenReturn(true, false);

    assertThatThrownBy(() -> TenantContext.call(TENANT, () -> staff.change(ID, false, null)))
        .isInstanceOfSatisfying(
            UserRefused.class,
            refusal -> assertThat(refusal.reason()).isEqualTo(Reason.LAST_ADMIN));

    InOrder order = inOrder(logins);
    order.verify(logins).apply(ID, ADMIN.changed(false, null));
    order.verify(logins).apply(ID, ADMIN);
  }

  @Test
  void otherChangesDoNotAskForTheAdministrators() {
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));

    StaffMember changed =
        TenantContext.call(TENANT, () -> staff.change(ID, null, Set.of("tenant-admin", "auditor")));

    assertThat(changed.roles()).containsExactlyInAnyOrder("tenant-admin", "auditor");
    verify(logins, never()).hasOpenAdministrator(any(), any());
  }

  @ParameterizedTest
  @CsvSource({"0,0", "0,101", "-1,25", "1000001,25"})
  void pageOutsideTheLimitsIsRefused(int first, int size) {
    assertThatThrownBy(() -> TenantContext.call(TENANT, () -> staff.page(first, size)))
        .isInstanceOf(UserRefused.class);
    verify(logins, never()).page(any(), anyInt(), anyInt());
  }

  @ParameterizedTest
  @CsvSource({"0,1", "1000000,100"})
  void pageAtTheLimitsIsRead(int first, int size) {
    StaffLogins.Page page = new StaffLogins.Page(List.of(), false);
    when(logins.page(TENANT, first, size)).thenReturn(page);

    assertThat(TenantContext.call(TENANT, () -> staff.page(first, size))).isSameAs(page);
  }
}
