package dev.chargeline.platform.web;

import dev.chargeline.platform.core.SignedLinks;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
class ProbeApplication {

  @Bean
  SignedLinks signedLinks() {
    return new SignedLinks(
        "a key only this test application has".getBytes(StandardCharsets.US_ASCII));
  }
}
