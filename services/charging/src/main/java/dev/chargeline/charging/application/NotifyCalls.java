package dev.chargeline.charging.application;

import dev.chargeline.charging.domain.Notice;
import java.net.URI;

public interface NotifyCalls {

  final class Refused extends RuntimeException {
    public Refused(String message) {
      super(message, null, false, false);
    }
  }

  final class Unheard extends RuntimeException {
    public Unheard(String message) {
      super(message, null, false, false);
    }
  }

  int tell(URI address, Notice.Kind kind);
}
