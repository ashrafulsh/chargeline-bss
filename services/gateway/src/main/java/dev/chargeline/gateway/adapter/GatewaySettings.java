package dev.chargeline.gateway.adapter;

import java.net.URI;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("chargeline.gateway")
record GatewaySettings(
    URI address,
    URI issuer,
    URI keycloak,
    URI commerce,
    String clientSecret,
    Set<String> hosts,
    @DefaultValue("20") int loginsPerMinute) {

  String realmInside() {
    return keycloak + issuer.getPath();
  }

  @Override
  public String toString() {
    return "GatewaySettings[address=" + address + ", issuer=" + issuer + "]";
  }
}
