package dev.chargeline.charging.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import dev.chargeline.charging.application.Notices;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class NoticeWorkerTest {

  @ParameterizedTest
  @CsvSource({"true,true,1", "false,true,0", "true,false,0"})
  void takesJobsOnlyWhenItCanSendThem(boolean port, boolean notices, int workers) {
    new ApplicationContextRunner()
        .withBean(Notices.class, () -> mock(Notices.class))
        .withUserConfiguration(NoticeWorker.class)
        .withPropertyValues(
            "chargeline.nchf.enabled=" + port, "chargeline.notify.enabled=" + notices)
        .run(started -> assertThat(started.getBeansOfType(NoticeWorker.class)).hasSize(workers));
  }
}
