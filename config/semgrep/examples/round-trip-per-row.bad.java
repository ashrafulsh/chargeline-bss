class Bad {

  private final JdbcClient database;
  private final RestClient service;
  private final StringRedisTemplate redis;
  private final KafkaTemplate<String, String> kafka;
  private final RabbitTemplate rabbit;
  private final BillRepository bills;

  void badForEachLoop(List<UUID> ids) {
    for (UUID id : ids) {
      database.sql("update bill set paid = true where id = ?").param(id).update();
    }
  }

  void badCountingLoop(List<UUID> ids) {
    for (int at = 0; at < ids.size(); at++) {
      service.get().uri("/bills/{id}", ids.get(at)).retrieve();
    }
  }

  void badWhile(Iterator<String> keys) {
    while (keys.hasNext()) {
      redis.delete(keys.next());
    }
  }

  void badForEachCall(List<String> texts) {
    texts.forEach(text -> kafka.send("topic", text));
  }

  void badForEachBlock(List<String> texts) {
    texts.forEach(
        text -> {
          rabbit.convertAndSend("queue", text);
        });
  }

  List<Bill> badStream(List<UUID> ids) {
    return ids.stream().map(id -> bills.findById(id)).toList();
  }

  boolean badMatch(List<UUID> ids) {
    return ids.stream().anyMatch(id -> bills.existsById(id));
  }

  void badLoopOverAPage(Page<Bill> page) {
    for (Bill bill : page.items()) {
      database.sql("update bill set paid = true where id = ?").param(bill.id()).update();
    }
  }

  void badLastOfSeveralStatements(List<Bill> all) {
    for (Bill bill : all) {
      bill.close();
      if (bill.isOpen()) {
        bills.save(bill);
      }
    }
  }
}
