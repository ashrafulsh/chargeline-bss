package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SequenceGapIT extends MediationTest {

  @Test
  void aMissingFileOpensAGapThatItsArrivalCloses() {
    line(NUMBER);

    loaded(file(42));
    assertThat(gaps()).isEmpty();
    assertThat(loaded(file(44)).state()).isEqualTo("DONE");
    assertThat(gaps()).containsExactly("43-43");
    loaded(file(43));

    assertThat(gaps()).isEmpty();
    assertThat(get(tomas(), "/sources").body().at("/items/0/lastSequence").asLong()).isEqualTo(44);
  }

  @Test
  void aFileInTheMiddleSplitsTheGap() {
    line(NUMBER);
    loaded(file(1));
    loaded(file(10));

    loaded(file(5));

    assertThat(gaps()).containsExactly("2-4", "6-9");
  }

  @Test
  void aRejectedFileLeavesItsNumberOpen() {
    line(NUMBER);
    loaded(file(1));

    var rejected = finished(accepted(upload(file(2).bytes(1, "6"))));

    assertThat(rejected.state()).isEqualTo("REJECTED");
    assertThat(rejected.rejectReason()).isEqualTo("FILE_TRAILER_MISMATCH");
    assertThat(rejected.rejectLine()).isEqualTo(3);
    assertThat(counts(rejected)).containsExactly(1L, 0L, 0L, 0L, 1L);
    assertThat(count("select count(*) from usage_record")).isEqualTo(1);
    assertThat(gaps()).containsExactly("2-2");
    assertThat(loaded(file(2)).state()).isEqualTo("DONE");
    assertThat(gaps()).isEmpty();
    everythingAddsUp();
  }

  @Test
  void aNumberIsUsedOnce() {
    line(NUMBER);
    loaded(file(1));

    Answer other = upload(new UsageFileText(SOURCE, 1).with("other", NUMBER, 5).bytes());

    assertThat(other.status()).isEqualTo(409);
    assertThat(other.problem()).isEqualTo("file.sequence-used");
  }

  private static UsageFileText file(long sequence) {
    return new UsageFileText(SOURCE, sequence).with("rec-" + sequence, NUMBER, 5);
  }

  private List<String> gaps() {
    return get(tomas(), "/sources")
        .body()
        .at("/items/0/gaps")
        .valueStream()
        .map(gap -> gap.get("from").asString() + "-" + gap.get("to").asString())
        .toList();
  }
}
