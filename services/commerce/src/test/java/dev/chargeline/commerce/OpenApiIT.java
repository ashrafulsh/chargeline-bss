package dev.chargeline.commerce;

import dev.chargeline.platform.test.KeycloakAdmin;
import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.OpenApiContract;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;

@ContextConfiguration(initializers = {LocalServices.class, LocalKeycloak.class})
@TestPropertySource(properties = "chargeline.activation=direct")
class OpenApiIT extends OpenApiContract {

  @Override
  protected String token() {
    return Administrator.of(CatalogTest.newOperator(), new KeycloakAdmin()).token();
  }
}
