package dev.chargeline.platform.messaging;

import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.OpenApiContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LocalServices.class)
class OpsOpenApiIT extends OpenApiContract {

  @Override
  protected String contract() {
    return "ops";
  }

  @Override
  protected String token() {
    return LocalServices.identity().withoutTenant("platform-admin");
  }
}
