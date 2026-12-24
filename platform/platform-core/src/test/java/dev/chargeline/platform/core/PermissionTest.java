package dev.chargeline.platform.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PermissionTest {

  @Test
  void aRoleHoldsWhatTheContractGivesIt() {
    assertThat(Permission.USER_MANAGE.isHeldBy(List.of("tenant-admin"))).isTrue();
    assertThat(Permission.BILLRUN_APPROVE.isHeldBy(List.of("agent", "finance-controller")))
        .isTrue();
  }

  @Test
  void whatIsNotGivenIsRefused() {
    assertThat(Permission.USER_MANAGE.isHeldBy(List.of("agent", "platform-admin"))).isFalse();
    assertThat(Permission.USER_MANAGE.isHeldBy(List.of())).isFalse();
    assertThat(Permission.USER_MANAGE.isHeldBy(List.of("mfa-required", "TENANT-ADMIN"))).isFalse();
  }

  @Test
  void aCustomerAndAPartnerNeverHoldAPermissionForTheWholeTenant() {
    assertThat(Permission.CUSTOMER_READ.isHeldBy(List.of("customer"))).isFalse();
    assertThat(Permission.ORDER_READ.isHeldBy(List.of("partner-api"))).isFalse();
    assertThat(Permission.CATALOG_READ.isHeldBy(List.of("partner-api"))).isFalse();
  }

  @Test
  void aPartIsHeldOnlyByTheRolesTheContractNamesForIt() {
    assertThat(Permission.CATALOG_READ.isHeldForAPartBy(List.of("partner-api"))).isTrue();
    assertThat(Permission.CATALOG_READ.isHeldForAPartBy(List.of("customer"))).isTrue();
    assertThat(Permission.CATALOG_READ.isHeldForAPartBy(List.of("agent"))).isFalse();
    assertThat(Permission.CATALOG_WRITE.isHeldForAPartBy(List.of("customer"))).isFalse();
  }

  @Test
  void theListForTheMenuNamesAlsoWhatCoversOnlyAPart() {
    assertThat(Permission.codesOf(List.of("customer")))
        .contains("customer.read", "invoice.read")
        .doesNotContain("note.read", "user.manage");
    assertThat(Permission.codesOf(List.of("platform-admin")))
        .containsExactly("ops.deadletter", "ops.reindex");
    assertThat(Permission.codesOf(List.of("no-such-role"))).isEmpty();
  }
}
