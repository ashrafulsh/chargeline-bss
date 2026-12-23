package dev.chargeline.gateway.adapter;

import org.springframework.cloud.gateway.server.mvc.filter.HttpHeadersFilter;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerRequest;

@Order
@Component
class BrowserAddress implements HttpHeadersFilter.RequestHttpHeadersFilter {

  @Override
  public HttpHeaders apply(HttpHeaders sent, ServerRequest request) {
    HttpHeaders headers = new HttpHeaders();
    headers.addAll(sent);
    headers.set("X-Forwarded-For", request.servletRequest().getRemoteAddr());
    return headers;
  }
}
