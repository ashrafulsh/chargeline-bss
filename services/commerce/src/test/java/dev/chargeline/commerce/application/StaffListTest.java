package dev.chargeline.commerce.application;

import static dev.chargeline.commerce.domain.StaffMember.Change.ofAccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import dev.chargeline.commerce.domain.StaffMember;
import dev.chargeline.commerce.domain.UserRefused;
import dev.chargeline.commerce.domain.UserRefused.Reason;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;

class StaffListTest {

  private static final UUID TENANT = UUID.fromString("0197a000-0000-7000-8000-00000000000a");
  private static final UUID ID = UUID.fromString("0197a000-0000-7000-8000-0000000000aa");
  private static final UUID CALLER = UUID.fromString("0197a000-0000-7000-8000-0000000000ca");
  private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
  private static final StaffMember ADMIN =
      new StaffMember(
          new StaffMember.Login(ID, "ada", "Ada", "Larkin"), true, Set.of("tenant-admin"));

  private static final Consumer<StaffMember> AS_READ = member -> {};

  private final StaffLogins logins = mock();
  private final Audit audit = mock();
  private final StaffList staff = new StaffList(logins, audit, Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  void callerManagesUsers() {
    when(logins.find(TENANT, CALLER)).thenReturn(Optional.of(ADMIN));
  }

  @Test
  void loginThatGotNoRolesIsTakenBack() {
    IllegalStateException outage = new IllegalStateException("away");
    when(logins.create(eq(TENANT), eq(ADMIN), anyString())).thenReturn(ID);
    doThrow(outage).when(logins).apply(ID, ofAccess(null, ADMIN.roles()));

    assertThatThrownBy(() -> TenantContext.call(TENANT, () -> staff.hire(CALLER, ADMIN)))
        .isSameAs(outage);

    verify(logins).delete(ID);
  }

  @Test
  void firstFailureIsNamedWhenTheLoginCannotBeTakenBackEither() {
    IllegalStateException outage = new IllegalStateException("away");
    IllegalStateException stillAway = new IllegalStateException("still away");
    when(logins.create(eq(TENANT), eq(ADMIN), anyString())).thenReturn(ID);
    doThrow(outage).when(logins).apply(ID, ofAccess(null, ADMIN.roles()));
    doThrow(stillAway).when(logins).delete(ID);

    assertThatThrownBy(() -> TenantContext.call(TENANT, () -> staff.hire(CALLER, ADMIN)))
        .isSameAs(outage)
        .hasSuppressedException(stillAway);
  }

  @Test
  void everyPasswordIsNew() {
    when(logins.create(eq(TENANT), eq(ADMIN), anyString())).thenReturn(ID);

    StaffList.Hired one = TenantContext.call(TENANT, () -> staff.hire(CALLER, ADMIN));
    StaffList.Hired two = TenantContext.call(TENANT, () -> staff.hire(CALLER, ADMIN));

    assertThat(one.password()).hasSize(20).isNotEqualTo(two.password());
    verify(logins).create(TENANT, ADMIN, one.password());
  }

  @Test
  void twoAdministratorsWhoLeaveAtTheSameTimeBothStay() {
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));
    when(logins.hasOpenAdministrator(TENANT, ID)).thenReturn(true, false);

    assertThatThrownBy(
            () ->
                TenantContext.call(
                    TENANT, () -> staff.change(CALLER, ID, AS_READ, ofAccess(false, null))))
        .isInstanceOfSatisfying(
            UserRefused.class,
            refusal -> assertThat(refusal.reason()).isEqualTo(Reason.LAST_ADMIN));

    InOrder order = inOrder(logins);
    order.verify(logins).apply(ID, ofAccess(false, null));
    order.verify(logins).apply(ID, ofAccess(true, null));
  }

  @Test
  void rolesGoBackAloneWhenTheLastAdministratorWouldLoseThem() {
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));
    when(logins.hasOpenAdministrator(TENANT, ID)).thenReturn(true, false);

    assertThatThrownBy(
            () ->
                TenantContext.call(
                    TENANT,
                    () -> staff.change(CALLER, ID, AS_READ, ofAccess(null, Set.of("agent")))))
        .isInstanceOf(UserRefused.class);

    InOrder order = inOrder(logins);
    order.verify(logins).apply(ID, ofAccess(null, Set.of("agent")));
    order.verify(logins).apply(ID, ofAccess(null, ADMIN.roles()));
  }

  @Test
  void whatChangedSinceItWasReadIsNotOverwritten() {
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));
    IllegalStateException stale = new IllegalStateException("stale");
    Consumer<StaffMember> notAsRead =
        member -> {
          throw stale;
        };

    assertThatThrownBy(
            () ->
                TenantContext.call(
                    TENANT, () -> staff.change(CALLER, ID, notAsRead, ofAccess(false, null))))
        .isSameAs(stale);

    verify(logins, never()).apply(any(), any());
  }

  @Test
  void theNameGoesBackTooWhenBothAdministratorsLeaveAtOnce() {
    StaffMember.Change all = new StaffMember.Change("Eda", "Lovelace", false, Set.of("agent"));
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));
    when(logins.hasOpenAdministrator(TENANT, ID)).thenReturn(true, false);

    assertRefusal(() -> staff.change(CALLER, ID, AS_READ, all), Reason.LAST_ADMIN);

    InOrder order = inOrder(logins);
    order.verify(logins).apply(ID, all);
    order.verify(logins).apply(ID, new StaffMember.Change("Ada", "Larkin", true, ADMIN.roles()));
  }

  @Test
  void aChangeIsWrittenDownBeforeItIsMade() {
    StaffMember.Change renamed = new StaffMember.Change(null, "Lovelace", null, null);
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));

    StaffMember after =
        TenantContext.call(TENANT, () -> staff.change(CALLER, ID, AS_READ, renamed));

    assertThat(after.login()).isEqualTo(new StaffMember.Login(ID, "ada", "Ada", "Lovelace"));
    InOrder order = inOrder(audit, logins);
    order
        .verify(audit)
        .recordAlone(
            Change.of("user.change", "user", "ada")
                .from(values("Larkin", "tenant-admin"))
                .to(values("Lovelace", "tenant-admin")));
    order.verify(logins).apply(ID, renamed);
    verifyNoMoreInteractions(audit);
  }

  @Test
  void aChangeThatCannotBeWrittenDownIsNotMade() {
    IllegalStateException full = new IllegalStateException("no room");
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));
    doThrow(full).when(audit).recordAlone(any());

    assertThatThrownBy(
            () ->
                TenantContext.call(
                    TENANT, () -> staff.change(CALLER, ID, AS_READ, ofAccess(true, null))))
        .isSameAs(full);
    assertThatThrownBy(() -> TenantContext.call(TENANT, () -> staff.hire(CALLER, ADMIN)))
        .isSameAs(full);

    verify(logins, never()).apply(any(), any());
    verify(logins, never()).create(any(), any(), any());
  }

  @Test
  void whatFailedIsWrittenDownToo() {
    IllegalStateException outage = new IllegalStateException("away");
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));
    doThrow(outage).when(logins).apply(any(), any());
    when(logins.create(eq(TENANT), eq(ADMIN), anyString()))
        .thenThrow(new UserRefused(Reason.NAME_TAKEN, "taken"));

    assertThatThrownBy(
            () ->
                TenantContext.call(
                    TENANT, () -> staff.change(CALLER, ID, AS_READ, ofAccess(true, null))))
        .isSameAs(outage);
    assertRefusal(() -> staff.hire(CALLER, ADMIN), Reason.NAME_TAKEN);

    InOrder order = inOrder(audit);
    order.verify(audit).recordAlone(argThat(change -> change.action().equals("user.change")));
    order.verify(audit).recordAlone(Change.of("user.change.failed", "user", "ada"));
    order
        .verify(audit)
        .recordAlone(Change.of("user.create", "user", "ada").to(values("Larkin", "tenant-admin")));
    order.verify(audit).recordAlone(Change.of("user.create.failed", "user", "ada"));
    order.verifyNoMoreInteractions();
  }

  private static Map<String, Object> values(String lastName, String... roles) {
    return Map.of(
        "firstName", "Ada", "lastName", lastName, "enabled", true, "roles", List.of(roles));
  }

  @Test
  void onlyWhatWasNamedIsWritten() {
    StaffMember agent = ADMIN.changed(ofAccess(null, Set.of("agent")));
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(agent));

    TenantContext.call(
        TENANT, () -> staff.change(CALLER, ID, AS_READ, ofAccess(null, Set.of("auditor"))));
    TenantContext.call(TENANT, () -> staff.change(CALLER, ID, AS_READ, ofAccess(false, null)));

    verify(logins).apply(ID, ofAccess(null, Set.of("auditor")));
    verify(logins).apply(ID, ofAccess(false, null));
  }

  @Test
  void callerWhoLostTheRoleChangesNothing() {
    List<Optional<StaffMember>> lost =
        List.of(
            Optional.empty(),
            Optional.of(ADMIN.changed(ofAccess(false, null))),
            Optional.of(ADMIN.changed(ofAccess(null, Set.of("agent")))));
    for (Optional<StaffMember> caller : lost) {
      when(logins.find(TENANT, CALLER)).thenReturn(caller);

      assertRefusal(() -> staff.hire(CALLER, ADMIN), Reason.CALLER_LEFT);
      assertRefusal(
          () -> staff.change(CALLER, ID, AS_READ, ofAccess(true, null)), Reason.CALLER_LEFT);
    }
    verify(logins, never()).create(any(), any(), any());
    verify(logins, never()).apply(any(), any());
  }

  @Test
  void loginThatWasNeverFinishedGivesItsNameBack() {
    when(logins.create(eq(TENANT), eq(ADMIN), anyString()))
        .thenThrow(new UserRefused(Reason.NAME_TAKEN, "taken"))
        .thenReturn(ID);
    when(logins.removeUnfinished(TENANT, "ada", NOW.minusSeconds(60))).thenReturn(true);

    assertThat(TenantContext.call(TENANT, () -> staff.hire(CALLER, ADMIN)).id()).isEqualTo(ID);
  }

  @Test
  void takenNameStaysTaken() {
    when(logins.create(eq(TENANT), eq(ADMIN), anyString()))
        .thenThrow(new UserRefused(Reason.NAME_TAKEN, "taken"));

    assertRefusal(() -> staff.hire(CALLER, ADMIN), Reason.NAME_TAKEN);
  }

  private static void assertRefusal(Callable<?> call, Reason reason) {
    assertThatThrownBy(() -> TenantContext.call(TENANT, call::call))
        .isInstanceOfSatisfying(
            UserRefused.class, refusal -> assertThat(refusal.reason()).isEqualTo(reason));
  }

  @Test
  void otherChangesDoNotAskForTheAdministrators() {
    when(logins.find(TENANT, ID)).thenReturn(Optional.of(ADMIN));

    StaffMember changed =
        TenantContext.call(
            TENANT,
            () ->
                staff.change(
                    CALLER, ID, AS_READ, ofAccess(null, Set.of("tenant-admin", "auditor"))));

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
