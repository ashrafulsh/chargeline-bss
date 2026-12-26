package dev.chargeline.platform.web;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.observation.SecurityObservationSettings;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration(
    beforeName = {
      "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
      "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration"
    })
@EnableConfigurationProperties(PlatformWebSettings.class)
class IdentityAutoConfiguration {

  private static final String AUDIENCE = "chargeline-api";

  @Bean
  TokenGate tokenGate(PlatformWebSettings settings, JsonMapper json) {
    return new TokenGate(settings, json);
  }

  @Bean
  JwtDecoder jwtDecoder(TokenGate gate) {
    return gate.decoderFor(AUDIENCE);
  }

  @Bean
  SecurityObservationSettings filtersWithoutSpans() {
    return SecurityObservationSettings.noObservations();
  }

  @Bean
  HttpFirewall firewall() {
    StrictHttpFirewall firewall = new StrictHttpFirewall();
    firewall.setAllowedHttpMethods(
        List.of("DELETE", "GET", "HEAD", "OPTIONS", "PATCH", "POST", "PUT", "QUERY"));
    return firewall;
  }

  @Bean
  SecurityFilterChain protectedByToken(
      HttpSecurity http, PlatformWebSettings settings, TokenGate gate, JwtDecoder decoder) {
    return gate.closeBehind(
            http.authorizeHttpRequests(
                paths ->
                    paths
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()
                        .requestMatchers("/actuator/health/**")
                        .permitAll()
                        .requestMatchers(settings.openPaths().toArray(String[]::new))
                        .permitAll()
                        .anyRequest()
                        .authenticated()),
            decoder)
        .build();
  }
}
