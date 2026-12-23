package dev.chargeline.fixture.adapter;

import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.messaging.Audit;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.NONE)
public class AuditedWrites implements WriteContract {

  interface Step {

    void run(Audit audit);
  }

  static class RealStep implements Step {

    @Override
    public void run(Audit audit) {
      audit.record("step");
    }
  }

  private final Audit audit = new Audit();
  private final Step step = new RealStep();

  @PostMapping("/direct")
  public void direct() {
    audit.record("direct");
  }

  @PutMapping("/lambda")
  public String inALambda() {
    return later(
        () -> {
          audit.record("lambda");
          return "";
        });
  }

  @DeleteMapping("/reference")
  public void byReference() {
    List.of("reference").forEach(audit::record);
  }

  @PatchMapping("/interface")
  public void behindAnInterface() {
    step.run(audit);
  }

  @Override
  public String write(String body) {
    direct();
    return body;
  }

  @GetMapping("/read")
  public String read() {
    return "";
  }

  @RequestMapping(value = "/read-too", method = RequestMethod.GET)
  public String readToo() {
    return "";
  }

  private static String later(Supplier<String> work) {
    return work.get();
  }
}
