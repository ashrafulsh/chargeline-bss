package dev.chargeline.gateway.adapter;

import java.net.URI;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("chargeline.gateway")
record GatewaySettings(
    URI address, URI issuer, URI keycloak, String clientSecret, Set<String> hosts) {

  String realmInside() {
    return keycloak + issuer.getPath();
  }

  @Override
  public String toString() {
    return "GatewaySettings[address=" + address + ", issuer=" + issuer + "]";
  }
}
