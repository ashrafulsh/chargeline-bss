package dev.chargeline.insight.domain;

import dev.chargeline.platform.core.AuditChain;
import java.util.HexFormat;
import java.util.Optional;

public final class ChainWalk {

  public enum Fault {
    GAP,
    CHANGED,
    REPEATED,
    STRAY
  }

  public record Finding(String service, long seq, Fault fault) {}

  public record Head(String service, long seq, String hash) {}

  private static final HexFormat HEX = HexFormat.of();

  private Head head;

  public ChainWalk(Head start) {
    this.head = start;
  }

  public static ChainWalk fromTheStart(String service) {
    return new ChainWalk(new Head(service, 0, HEX.formatHex(AuditChain.start())));
  }

  public Optional<Finding> step(Recorded next) {
    long expected = head.seq() + 1;
    if (next.seq() < expected) {
      return found(next.seq(), Fault.REPEATED);
    }
    boolean whole = next.prevHash().equals(head.hash()) && next.hash().equals(recomputed(next));
    head = new Head(head.service(), next.seq(), next.hash());
    if (next.seq() > expected) {
      return found(expected, Fault.GAP);
    }
    return whole ? Optional.empty() : found(expected, Fault.CHANGED);
  }

  public Optional<Finding> endsAt(Head known) {
    if (known.seq() > head.seq()) {
      return found(head.seq() + 1, Fault.GAP);
    }
    return known.equals(head) ? Optional.empty() : found(known.seq(), Fault.CHANGED);
  }

  public Head head() {
    return head;
  }

  private static String recomputed(Recorded entry) {
    return HEX.formatHex(AuditChain.next(HEX.parseHex(entry.prevHash()), entry.entry()));
  }

  private Optional<Finding> found(long seq, Fault fault) {
    return Optional.of(new Finding(head.service(), seq, fault));
  }
}
