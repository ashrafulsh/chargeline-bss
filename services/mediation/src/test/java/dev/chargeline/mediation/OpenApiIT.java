package dev.chargeline.mediation;

import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.OpenApiContract;
import dev.chargeline.platform.test.TestIdentity;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LocalServices.class)
class OpenApiIT extends OpenApiContract {

  @Override
  protected String token() {
    return LocalServices.identity().staff(TestIdentity.LARKFIELD, "billing-operator");
  }
}
