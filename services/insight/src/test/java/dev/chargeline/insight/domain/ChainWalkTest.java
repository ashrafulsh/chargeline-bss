package dev.chargeline.insight.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.chargeline.insight.Chains;
import dev.chargeline.insight.domain.ChainWalk.Fault;
import dev.chargeline.insight.domain.ChainWalk.Finding;
import dev.chargeline.insight.domain.ChainWalk.Head;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChainWalkTest {

  private final List<Recorded> chain = Chains.of(UUID.randomUUID(), "commerce", 5);

  @Test
  void aWholeChainHasNoFinding() {
    ChainWalk walk = ChainWalk.fromTheStart("commerce");

    assertThat(findings(walk, chain)).isEmpty();
    assertThat(walk.head()).isEqualTo(new Head("commerce", 5, chain.getLast().hash()));
    assertThat(walk.endsAt(walk.head())).isEmpty();
  }

  @Test
  void aMissingEntryIsAGapAtItsNumberAndIsReportedOnce() {
    assertThat(findings(ChainWalk.fromTheStart("commerce"), without(3)))
        .containsExactly(new Finding("commerce", 3, Fault.GAP));
    assertThat(findings(ChainWalk.fromTheStart("commerce"), without(1)))
        .containsExactly(new Finding("commerce", 1, Fault.GAP));
  }

  @Test
  void aChangedEntryIsNamedByItsNumber() {
    List<Recorded> changed =
        chain.stream()
            .map(entry -> entry.seq() == 2 ? Chains.withReason(entry, "another") : entry)
            .toList();

    assertThat(findings(ChainWalk.fromTheStart("commerce"), changed))
        .containsExactly(new Finding("commerce", 2, Fault.CHANGED));
  }

  @Test
  void aChainThatWasWorkedOutAgainDoesNotFitTheOldHead() {
    ChainWalk walk = new ChainWalk(new Head("commerce", 2, chain.get(1).hash()));
    List<Recorded> other = Chains.of(chain.getFirst().tenantId(), "commerce", 3);

    assertThat(walk.step(other.getLast())).contains(new Finding("commerce", 3, Fault.CHANGED));
  }

  @Test
  void anOldNumberAgainIsReportedAndTheChainGoesOn() {
    ChainWalk walk = ChainWalk.fromTheStart("commerce");
    findings(walk, chain.subList(0, 3));

    assertThat(walk.step(chain.get(1))).contains(new Finding("commerce", 2, Fault.REPEATED));
    assertThat(findings(walk, chain.subList(3, 5))).isEmpty();
  }

  @Test
  void anEndThatIsMissingOrOtherIsFound() {
    ChainWalk walk = ChainWalk.fromTheStart("commerce");
    findings(walk, chain.subList(0, 3));

    assertThat(walk.endsAt(new Head("commerce", 5, chain.getLast().hash())))
        .contains(new Finding("commerce", 4, Fault.GAP));
    assertThat(walk.endsAt(new Head("commerce", 3, "0".repeat(64))))
        .contains(new Finding("commerce", 3, Fault.CHANGED));
  }

  private List<Recorded> without(long seq) {
    return chain.stream().filter(entry -> entry.seq() != seq).toList();
  }

  private static List<Finding> findings(ChainWalk walk, List<Recorded> entries) {
    return entries.stream().map(walk::step).flatMap(Optional::stream).toList();
  }
}
