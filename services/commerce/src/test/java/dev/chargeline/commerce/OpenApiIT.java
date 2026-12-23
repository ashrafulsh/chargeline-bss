package dev.chargeline.commerce;

import dev.chargeline.platform.test.LocalKeycloak;
import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.OpenApiContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = {LocalServices.class, LocalKeycloak.class})
class OpenApiIT extends OpenApiContract {}
