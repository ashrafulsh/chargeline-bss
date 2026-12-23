class Good {

  private final JdbcClient database;
  private final RestClient service;
  private final BillRepository bills;

  void goodOneStatement(List<UUID> ids) {
    database.sql("update bill set paid = true where id = any(?)").param(ids).update();
  }

  List<String> goodMappingAfterwards(List<UUID> ids) {
    return bills.findAllById(ids).stream().map(bill -> bill.name()).toList();
  }

  int goodLoopOverOneAnswer(List<UUID> ids) {
    int open = 0;
    for (Bill bill : bills.findAllById(ids)) {
      open += bill.isOpen() ? 1 : 0;
    }
    return open;
  }

  void goodLoopWithoutCalls(List<Bill> all) {
    for (Bill bill : all) {
      bill.close();
    }
    bills.saveAll(all);
  }

  String goodSingleCall(UUID id) {
    return service.get().uri("/bills/{id}", id).retrieve().body(String.class);
  }

  void goodLoopOverChunks(List<UUID> ids) {
    for (List<UUID> chunk : Chunks.of(ids, 500)) {
      database.sql("update bill set paid = true where id = any(?)").param(chunk).update();
    }
  }
}
