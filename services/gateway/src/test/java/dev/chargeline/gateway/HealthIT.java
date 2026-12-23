package dev.chargeline.gateway;

import dev.chargeline.platform.test.HealthContract;
import dev.chargeline.platform.test.LocalLogin;
import org.springframework.test.context.ContextConfiguration;

@ContextConfiguration(initializers = LocalLogin.class)
class HealthIT extends HealthContract {}
