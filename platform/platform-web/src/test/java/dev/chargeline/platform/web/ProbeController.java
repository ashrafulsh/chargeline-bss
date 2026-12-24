package dev.chargeline.platform.web;

import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.SignedInIsEnough;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/probe")
class ProbeController {

  record Seen(UUID tenant, List<UUID> owners) {}

  private final ProbeRows rows;

  ProbeController(ProbeRows rows) {
    this.rows = rows;
  }

  @TenantSource(Kind.TOKEN)
  @SignedInIsEnough
  @GetMapping("/token")
  Seen token() {
    return seen();
  }

  @TenantSource(Kind.TOKEN)
  @SignedInIsEnough
  @PostMapping("/token")
  Seen add(@RequestBody Map<String, String> body) {
    rows.add(body.get("label"));
    return seen();
  }

  @TenantSource(Kind.TOKEN)
  @SignedInIsEnough
  @GetMapping("/slow")
  Seen slow() {
    return new Seen(
        TenantContext.require(),
        rows.ownersAfter(ThreadLocalRandom.current().nextInt(20) / 1000.0));
  }

  @TenantSource(value = Kind.SIGNED_LINK, link = "payment")
  @GetMapping("/pay/{token}")
  Seen payment() {
    return seen();
  }

  @TenantSource(value = Kind.SIGNED_LINK, link = "callback")
  @GetMapping("/pay/callback/{token}")
  Seen callback() {
    return seen();
  }

  @TenantSource(Kind.SLUG)
  @GetMapping("/care/{slug}/link")
  Seen slug() {
    return seen();
  }

  @TenantSource(
      value = Kind.SERVICE_PATH,
      role = {"svc-billing", "svc-charging"})
  @GetMapping("/internal/{tenantId}/bill-to")
  Seen servicePath() {
    return seen();
  }

  @TenantSource(Kind.PLATFORM)
  @SignedInIsEnough
  @GetMapping("/platform")
  Seen platform() {
    return seen();
  }

  @TenantSource(Kind.NONE)
  @GetMapping("/open")
  Seen open() {
    return seen();
  }

  @TenantSource(Kind.TOKEN)
  @RequiresPermission(Permission.USER_MANAGE)
  @PostMapping("/guarded")
  Seen guarded(@RequestBody Map<String, String> body) {
    return seen();
  }

  @TenantSource(Kind.TOKEN)
  @RequiresPermission(Permission.CUSTOMER_READ)
  @GetMapping("/guarded/{id}")
  Seen guardedRow() {
    return seen();
  }

  @TenantSource(Kind.TOKEN)
  @RequiresPermission(value = Permission.CATALOG_READ, partToo = true)
  @GetMapping("/open-for-a-part")
  String openForAPart() {
    return Caller.current().orElseThrow().role();
  }

  @TenantSource(Kind.PLATFORM)
  @RequiresPermission(Permission.OPS_REINDEX)
  @PostMapping("/platform/guarded")
  Seen guardedPlatform() {
    return seen();
  }

  @TenantSource(Kind.TOKEN)
  @GetMapping("/unguarded")
  Seen unguarded() {
    return seen();
  }

  @GetMapping("/undeclared")
  Seen undeclared() {
    return seen();
  }

  private Seen seen() {
    return new Seen(TenantContext.current().orElse(null), rows.owners());
  }
}
