package dev.chargeline.platform.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;

final class StrictParameters {

  private StrictParameters() {}

  static void require(HandlerMethod handler, HttpServletRequest request) {
    for (MethodParameter parameter : handler.getMethodParameters()) {
      RequestParam named = parameter.getParameterAnnotation(RequestParam.class);
      if (named != null && parameter.getParameterType() != String.class) {
        requireValue(
            named.name().isEmpty() ? parameter.getParameter().getName() : named.name(), request);
      }
    }
  }

  private static void requireValue(String name, HttpServletRequest request) {
    String text = request.getParameter(name);
    if (text != null
        && (text.isEmpty() || !text.equals(text.strip()) || !text.equals(text.trim()))) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST,
          "parameter-invalid",
          "Leave out " + name + " or give it a value without spaces around it.");
    }
  }
}
