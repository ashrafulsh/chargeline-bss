package dev.chargeline.commerce.adapter;

import java.time.Instant;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

@Component
class MomentReader implements Converter<String, Instant> {

  @Override
  public Instant convert(String text) {
    return Instant.parse(text);
  }
}
