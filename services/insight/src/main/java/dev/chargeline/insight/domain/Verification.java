package dev.chargeline.insight.domain;

import dev.chargeline.insight.domain.ChainWalk.Fault;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Verification(UUID id, Instant askedAt, Instant finishedAt, List<Chain> chains) {

  public record Chain(String service, long entries, Long brokenAt, Fault fault) {

    public static Chain whole(String service, long entries) {
      return new Chain(service, entries, null, null);
    }

    public static Chain broken(ChainWalk.Finding finding) {
      return new Chain(finding.service(), finding.seq() - 1, finding.seq(), finding.fault());
    }
  }
}
