package dev.chargeline.fixture.adapter;

import org.springframework.web.bind.annotation.RestController;

@RestController
public class UnauditedFromAContract implements WriteContract {

  @Override
  public String write(String body) {
    return body;
  }
}
