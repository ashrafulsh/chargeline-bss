package dev.chargeline.fixture.adapter;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UnauditedAny {

  @RequestMapping("/x")
  public void write() {}
}
