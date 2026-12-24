package dev.chargeline.commerce;

import dev.chargeline.platform.test.KeycloakAdmin;
import dev.chargeline.platform.test.LocalServices;
import java.util.List;
import java.util.Map;
import java.util.UUID;

record Administrator(String username, String id, UUID tenant) {

  static Administrator of(UUID tenant, KeycloakAdmin keycloak) {
    String username = "a" + UUID.randomUUID().toString().substring(0, 18);
    String id = keycloak.create(username, Map.of("tenant_id", List.of(tenant.toString())));
    keycloak.giveRole(username, "tenant-admin");
    return new Administrator(username, id, tenant);
  }

  String token() {
    return LocalServices.identity()
        .token(
            Map.of(
                "sub",
                id,
                "tenant_id",
                tenant.toString(),
                "roles",
                List.of("tenant-admin", "catalog-manager", "agent-supervisor")));
  }
}
