package dev.chargeline.fixture.adapter;

import org.springframework.web.bind.annotation.RestController;

@RestController
public class ControllerWithoutSource {

  public String answersThroughAGeneratedInterface() {
    return "";
  }
}
