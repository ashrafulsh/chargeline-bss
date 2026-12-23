package dev.chargeline.fixture.adapter;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UnauditedComposed {

  @Retention(RetentionPolicy.RUNTIME)
  @RequestMapping(method = RequestMethod.POST)
  @interface Command {}

  @Command
  public void write() {}
}
