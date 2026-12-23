package dev.chargeline.fixture.adapter;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UnauditedPosted {

  @PostMapping("/x")
  public void write() {}
}
