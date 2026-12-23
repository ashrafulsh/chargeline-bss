package dev.chargeline.platform.web;

import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/rules")
@TenantSource(Kind.TOKEN)
class RulesController {

  record Item(UUID id, String label) {}

  record Slice(List<Item> items, String next) {}

  private final RulesRows rows;
  private final Cursors cursors;

  RulesController(RulesRows rows, Cursors cursors) {
    this.rows = rows;
    this.cursors = cursors;
  }

  @Idempotent
  @RequiresPermission(Permission.USER_MANAGE)
  @PostMapping
  ResponseEntity<Item> add(@RequestBody Map<String, String> body) {
    String label = body.get("label");
    UUID id = rows.add(label);
    if (label.startsWith("refused")) {
      throw new IllegalStateException("refused after the write");
    }
    if (label.startsWith("declined")) {
      return ResponseEntity.status(HttpStatus.CONFLICT).body(new Item(id, label));
    }
    return ResponseEntity.created(URI.create("/rules/" + id)).eTag("0").body(new Item(id, label));
  }

  @Idempotent
  @RequiresPermission(Permission.OPS_DEADLETTER)
  @TenantSource(Kind.PLATFORM)
  @PostMapping("/of-all")
  ResponseEntity<Void> addForAll() {
    return ResponseEntity.noContent().build();
  }

  @RequiresPermission(Permission.USER_MANAGE)
  @GetMapping
  Slice list(
      @RequestParam String prefix,
      @RequestParam(required = false) Integer limit,
      @RequestParam(required = false) String after) {
    int size = Cursors.size(limit);
    String list = "rules?prefix=" + prefix;
    List<Item> found = rows.after(prefix, cursors.read(list, after, 2), size + 1);
    return found.size() <= size
        ? new Slice(found, null)
        : new Slice(
            found.subList(0, size),
            cursors.after(list, found.get(size - 1).label(), found.get(size - 1).id().toString()));
  }

  @RequiresPermission(Permission.USER_MANAGE)
  @GetMapping("/{id}")
  ResponseEntity<Item> read(@PathVariable UUID id) {
    return ResponseEntity.ok().eTag(EntityTags.of(rows.version(id))).body(new Item(id, ""));
  }

  @RequiresPermission(Permission.USER_MANAGE)
  @PatchMapping("/{id}")
  ResponseEntity<Item> rename(
      @PathVariable UUID id,
      @RequestHeader(name = "If-Match", required = false) String match,
      @RequestBody Map<String, String> body) {
    long version = EntityTags.version(match);
    if (rows.rename(id, version, body.get("label")) == 0) {
      throw EntityTags.stale();
    }
    return ResponseEntity.ok()
        .eTag(EntityTags.of(version + 1))
        .body(new Item(id, body.get("label")));
  }
}
