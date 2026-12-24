package dev.chargeline.platform.telemetry;

import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@SpringBootConfiguration
@EnableAutoConfiguration
@Import({ShopApplication.Shop.class, ShopApplication.Refusals.class})
class ShopApplication {

  static final AtomicReference<String> SEEN_TRACE = new AtomicReference<>();

  @RestController
  static class Shop {

    private static final Logger LOG = LoggerFactory.getLogger(Shop.class);

    @GetMapping("/pay/{token}")
    String pay(@PathVariable String token, @RequestParam(required = false) String back) {
      SEEN_TRACE.set(MDC.get("traceId"));
      return "paid";
    }

    @GetMapping("/refuse/{token}")
    String refuse(@PathVariable String token) {
      throw new ErrorResponseException(HttpStatus.CONFLICT);
    }

    @GetMapping("/break/{token}")
    String breakDown(@PathVariable String token) {
      throw new IllegalStateException("no account for mira@example.com");
    }

    @GetMapping("/say")
    String say(@RequestParam String text) {
      LOG.info("somebody said {}", text);
      LOG.warn("and it failed", new IllegalArgumentException("bad: " + text));
      return "said";
    }
  }

  @RestControllerAdvice
  static class Refusals {

    @ExceptionHandler
    ProblemDetail refused(ErrorResponseException refusal) {
      return refusal.getBody();
    }
  }
}
