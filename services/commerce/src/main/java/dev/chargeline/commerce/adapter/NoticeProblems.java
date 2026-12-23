package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.domain.NoticeRefused;
import dev.chargeline.platform.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class NoticeProblems {

  @ExceptionHandler
  ProblemDetail refused(NoticeRefused refused) {
    return Problems.of(HttpStatus.BAD_REQUEST, refused.code(), refused.getMessage());
  }
}
