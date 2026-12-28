package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RenamedSameContentIT extends MediationTest {

  @Test
  void anotherNameDoesNotMakeAnotherFile() {
    line(NUMBER);
    byte[] file = new UsageFileText(SOURCE, 1).with("rec-1", NUMBER, 5).bytes();
    accepted(upload("monday.txt", file));

    Answer renamed = upload("tuesday.txt", file);

    assertThat(renamed.status()).isEqualTo(409);
    assertThat(renamed.problem()).isEqualTo("file.already-received");
  }
}
