package dev.chargeline.gateway.adapter;

import java.util.Objects;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@ControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class PageNotFound {

  @ExceptionHandler
  ResponseEntity<Object> answer(NoResourceFoundException missing, WebRequest request) {
    String accept = Objects.requireNonNullElse(request.getHeader(HttpHeaders.ACCEPT), "");
    ResponseEntity.BodyBuilder notFound = ResponseEntity.status(HttpStatus.NOT_FOUND);
    return accept.contains(MediaType.TEXT_HTML_VALUE)
        ? notFound
            .contentType(MediaType.TEXT_HTML)
            .cacheControl(CacheControl.noCache())
            .body(new ClassPathResource("static/index.html"))
        : notFound.contentType(MediaType.APPLICATION_PROBLEM_JSON).body(missing.getBody());
  }
}
