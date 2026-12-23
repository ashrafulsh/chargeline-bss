package dev.chargeline.fixture.adapter;

import dev.chargeline.platform.messaging.Audit;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UnauditedRunnable {

  static class SomeoneElsesJob implements Runnable {

    @Override
    public void run() {
      new Audit().record("job");
    }
  }

  @PostMapping("/x")
  public void write() {
    Runnable nothing = List::of;
    nothing.run();
  }
}
