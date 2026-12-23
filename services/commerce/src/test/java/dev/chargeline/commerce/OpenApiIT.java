package dev.chargeline.commerce;

import dev.chargeline.platform.test.LocalServices;
import dev.chargeline.platform.test.OpenApiContract;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LocalServices.class)
class OpenApiIT extends OpenApiContract {}
