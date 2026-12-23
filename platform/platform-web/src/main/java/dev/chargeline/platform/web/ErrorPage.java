package dev.chargeline.platform.web;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import jakarta.servlet.RequestDispatcher;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.NONE)
class ErrorPage implements ErrorController {

  @RequestMapping("/error")
  ProblemDetail problem(
      @RequestAttribute(name = RequestDispatcher.ERROR_STATUS_CODE, required = false)
          Integer status) {
    return ProblemDetail.forStatus(status == null ? HttpStatus.NOT_FOUND.value() : status);
  }
}
