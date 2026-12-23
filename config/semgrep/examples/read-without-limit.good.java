class Good {

  private final JdbcClient database;
  private final BillRepository bills;

  List<Bill> goodPage(UUID after) {
    return database
        .sql("select id, total from bill where id > ? order by id limit ?")
        .params(after, 25)
        .query(Bill.class)
        .list();
  }

  List<Bill> goodNamedIds(UUID[] ids) {
    return database
        .sql("select id, total from bill where id = any(?)")
        .param(ids)
        .query(Bill.class)
        .list();
  }

  List<UUID> goodAsManyAsWereSent(UUID[] ids) {
    return database
        .sql("insert into bill (id) select id from unnest(?) as id returning id")
        .param(ids)
        .query(UUID.class)
        .list();
  }

  List<Bill> goodPageOfARepository() {
    return bills.findAll(PageRequest.of(0, 25)).getContent();
  }

  long goodSingleValue() {
    return database.sql("select count(*) from bill").query(Long.class).single();
  }
}
