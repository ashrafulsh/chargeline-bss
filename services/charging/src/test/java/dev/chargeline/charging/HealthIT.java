package dev.chargeline.charging;

import dev.chargeline.platform.test.HealthContract;
import dev.chargeline.platform.test.LocalServices;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LocalServices.class)
class HealthIT extends HealthContract {}
