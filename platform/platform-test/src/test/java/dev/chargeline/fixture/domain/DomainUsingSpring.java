package dev.chargeline.fixture.domain;

import org.springframework.util.StringUtils;

public final class DomainUsingSpring {

  public boolean blank(String text) {
    return !StringUtils.hasText(text);
  }
}
