package dev.chargeline.mediation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class SameFileTwiceIT extends MediationTest {

  @Test
  void theSecondUploadNamesTheFirst() {
    line(NUMBER);
    byte[] file = new UsageFileText(SOURCE, 1).with("rec-1", NUMBER, 5).bytes();
    var first = finished(accepted(upload(file)));

    Answer second = upload(file);

    assertThat(second.status()).isEqualTo(409);
    assertThat(second.problem()).isEqualTo("file.already-received");
    assertThat(second.text("fileId")).isEqualTo(first.id().toString());
    assertThat(count("select count(*) from usage_file")).isEqualTo(1);
    assertThat(count("select count(*) from usage_record")).isEqualTo(1);
  }

  @Test
  void uploadsAtTheSameMomentLeaveOneFile() throws Exception {
    line(NUMBER);
    byte[] file = new UsageFileText(SOURCE, 1).with("rec-1", NUMBER, 5).bytes();
    List<Callable<Integer>> uploads = new ArrayList<>();
    for (int no = 0; no < 8; no++) {
      uploads.add(() -> upload(file).status());
    }

    List<Integer> answers = new ArrayList<>();
    try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
      for (var done : threads.invokeAll(uploads)) {
        answers.add(done.get());
      }
    }

    assertThat(answers).containsOnlyOnce(202).containsOnly(202, 409);
    assertThat(count("select count(*) from usage_file")).isEqualTo(1);
  }
}
