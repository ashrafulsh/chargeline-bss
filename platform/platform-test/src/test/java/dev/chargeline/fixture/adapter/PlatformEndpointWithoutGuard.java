package dev.chargeline.fixture.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import org.springframework.web.bind.annotation.GetMapping;

public class PlatformEndpointWithoutGuard {

  @TenantSource(Kind.PLATFORM)
  @GetMapping("/dead-letters")
  String answers() {
    return "";
  }
}
