package dev.chargeline.platform.web;

import java.net.URL;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("chargeline")
record PlatformWebSettings(Identity identity, @DefaultValue List<String> openPaths) {

  record Identity(String issuer, URL keys) {}
}
