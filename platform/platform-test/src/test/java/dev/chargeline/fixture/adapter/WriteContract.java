package dev.chargeline.fixture.adapter;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

public interface WriteContract {

  @RequestMapping(value = "/contract", method = RequestMethod.PATCH)
  String write(String body);
}
