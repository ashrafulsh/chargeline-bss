package dev.chargeline.gateway.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.session.MapSession;
import org.springframework.session.MapSessionRepository;

class ReadableSessionsTest {

  private final MapSessionRepository stored =
      new MapSessionRepository(new ConcurrentHashMap<>()) {
        @Override
        public void save(MapSession session) {
          if (session.getAttribute("ended") != null) {
            throw new IllegalStateException("Session was invalidated");
          }
          super.save(session);
        }
      };
  private final ReadableSessions<MapSession> sessions = new ReadableSessions<>(stored);

  @Test
  void sessionThatEndedDuringTheCallIsNotStoredAgainAndTheAnswerGoesOut() {
    MapSession session = sessions.createSession();
    session.setAttribute("ended", true);

    assertThatCode(() -> sessions.save(session)).doesNotThrowAnyException();
    assertThat(sessions.findById(session.getId())).isNull();
  }

  @Test
  void openSessionIsStored() {
    MapSession session = sessions.createSession();
    sessions.save(session);
    assertThat(sessions.findById(session.getId())).isNotNull();
  }
}
