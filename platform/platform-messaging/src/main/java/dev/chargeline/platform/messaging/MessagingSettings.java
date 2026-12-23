package dev.chargeline.platform.messaging;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("chargeline.messaging")
record MessagingSettings(
    @DefaultValue({"500ms", "2s", "8s"}) List<Duration> retries,
    @DefaultValue("1m") Duration strictRetry,
    @DefaultValue("1") int replicas) {}
