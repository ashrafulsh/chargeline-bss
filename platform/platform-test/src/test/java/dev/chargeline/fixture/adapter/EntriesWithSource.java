package dev.chargeline.fixture.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
public class EntriesWithSource {

  public String answers() {
    return "";
  }

  @TenantSource(Kind.JOB)
  @Scheduled(fixedDelay = 1000)
  void sweeps() {}
}
