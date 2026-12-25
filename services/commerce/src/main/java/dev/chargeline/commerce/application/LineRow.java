package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.Barred;
import dev.chargeline.commerce.domain.LineRules.Parts;
import dev.chargeline.commerce.domain.Subscription;
import java.util.UUID;

public record LineRow(Subscription line, Resources resources, Barred barred) {

  public record Resources(
      UUID numberId, String number, UUID simId, String iccid, String supi, String accessRef) {

    String name() {
      return number == null ? accessRef : number;
    }
  }

  static LineRow of(Subscription line, Parts parts) {
    return new LineRow(
        line,
        new Resources(parts.numberId(), null, parts.simId(), null, null, parts.accessRef()),
        Barred.NONE);
  }

  LineRow after(Subscription next) {
    return new LineRow(next, resources, barred);
  }

  LineRow confirmed(Barred now) {
    return new LineRow(line, resources, now);
  }

  public boolean isApplying() {
    return line.state().isLive() && barred != line.wantedInTheNetwork();
  }
}
