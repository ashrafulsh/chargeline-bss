package dev.chargeline.platform.web;

import static dev.chargeline.platform.test.TestIdentity.LARKFIELD;
import static dev.chargeline.platform.test.TestIdentity.QUILLON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.test.LocalServices;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = LocalServices.class)
class TenantIsolationIT {

  @Autowired private ProbeRows rows;

  private UUID ofLarkfield;
  private UUID ofQuillon;

  @BeforeEach
  void oneRowEach() {
    ofLarkfield = TenantContext.call(LARKFIELD, () -> rows.add("larkfield"));
    ofQuillon = TenantContext.call(QUILLON, () -> rows.add("quillon"));
  }

  @Test
  void selectReturnsOnlyOwnRows() {
    assertThat(TenantContext.call(LARKFIELD, rows::owners)).containsExactly(LARKFIELD);
    assertThat(TenantContext.call(QUILLON, rows::owners)).containsExactly(QUILLON);
  }

  @Test
  void rowsOfAnotherTenantCannotBeChanged() {
    assertThat(TenantContext.call(LARKFIELD, () -> rows.rename(ofQuillon, "taken"))).isZero();
    assertThat(TenantContext.call(LARKFIELD, () -> rows.remove(ofQuillon))).isZero();
    assertThat(TenantContext.call(LARKFIELD, () -> rows.rename(ofLarkfield, "own"))).isOne();
  }

  @Test
  void aRowCannotBeWrittenForAnotherTenant() {
    assertThatThrownBy(() -> TenantContext.call(LARKFIELD, () -> rows.addFor(QUILLON, "smuggled")))
        .hasStackTraceContaining("violates row-level security policy");
  }

  @Test
  void withoutATenantThereAreNoRows() {
    assertThat(rows.owners()).isEmpty();
    assertThatThrownBy(() -> rows.addFor(LARKFIELD, "nobody"))
        .hasStackTraceContaining("violates row-level security policy");
  }
}
