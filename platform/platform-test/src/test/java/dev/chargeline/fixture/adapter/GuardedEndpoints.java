package dev.chargeline.fixture.adapter;

import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.SignedInIsEnough;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
public class GuardedEndpoints {

  @RequiresPermission(Permission.USER_MANAGE)
  public String guarded() {
    return "";
  }

  @SignedInIsEnough
  public String forEverybody() {
    return "";
  }

  @TenantSource(Kind.NONE)
  public String open() {
    return "";
  }
}
