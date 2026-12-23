package dev.chargeline.commerce;

import dev.chargeline.platform.test.KeycloakAdmin;
import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.OpenApiContract;
import dev.chargeline.platform.test.TestIdentity;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = {LocalServices.class, LocalKeycloak.class})
class OpenApiIT extends OpenApiContract {

  @Override
  protected String token() {
    return Administrator.of(TestIdentity.LARKFIELD, new KeycloakAdmin()).token();
  }
}
