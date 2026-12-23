package dev.chargeline.gateway.adapter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

record ReadableSessions<S extends Session>(SessionRepository<S> stored)
    implements SessionRepository<S> {

  private static final Logger LOG = LoggerFactory.getLogger(ReadableSessions.class);

  @Override
  public S createSession() {
    return stored.createSession();
  }

  @Override
  public void save(S session) {
    try {
      stored.save(session);
    } catch (IllegalStateException ended) {
      LOG.info("a session ended while its call was running: {}", ended.getMessage());
    }
  }

  @Override
  public S findById(String id) {
    try {
      return stored.findById(id);
    } catch (SerializationException older) {
      LOG.info("a session that this version cannot read has ended: {}", older.getMessage());
      stored.deleteById(id);
      return null;
    }
  }

  @Override
  public void deleteById(String id) {
    stored.deleteById(id);
  }
}
