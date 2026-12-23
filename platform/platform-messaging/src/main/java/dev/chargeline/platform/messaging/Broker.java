package dev.chargeline.platform.messaging;

import java.util.List;
import java.util.Set;
import java.util.UUID;

interface Broker {

  record Row(long id, UUID eventId, String target, String key, Integer partition, String body) {}

  String destination();

  Set<Long> send(List<Row> rows);

  void repair();
}
