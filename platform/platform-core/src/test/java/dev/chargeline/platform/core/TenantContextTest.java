package dev.chargeline.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class TenantContextTest {

  private static final UUID A = UUID.fromString("0197a000-0000-7000-8000-00000000000a");
  private static final UUID B = UUID.fromString("0197a000-0000-7000-8000-00000000000b");

  @Test
  void theTenantIsKnownInsideAndGoneAfterwards() throws Exception {
    assertThat(TenantContext.<UUID, Exception>call(A, TenantContext::require)).isEqualTo(A);
    assertThat(TenantContext.current()).isEmpty();
  }

  @Test
  void anInnerTenantEndsWithItsBlock() throws Exception {
    UUID after =
        TenantContext.<UUID, Exception>call(
            A,
            () -> {
              assertThat(TenantContext.<UUID, Exception>call(B, TenantContext::require))
                  .isEqualTo(B);
              return TenantContext.require();
            });
    assertThat(after).isEqualTo(A);
  }

  @Test
  void codeThatNeedsATenantStopsWithoutOne() {
    assertThatThrownBy(TenantContext::require)
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("no tenant is set");
  }

  @Test
  void anotherThreadDoesNotSeeTheTenant() throws Exception {
    try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
      boolean seen =
          TenantContext.<Boolean, Exception>call(
              A,
              () ->
                  CompletableFuture.supplyAsync(() -> TenantContext.current().isPresent(), threads)
                      .get());
      assertThat(seen).isFalse();
    }
  }
}
