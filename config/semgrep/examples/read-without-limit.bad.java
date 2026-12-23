class Bad {

  private final JdbcClient database;
  private final JdbcTemplate template;
  private final BillRepository bills;

  List<Bill> badList() {
    return database.sql("select id, total from bill order by id").query(Bill.class).list();
  }

  List<Bill> badListWithParameters(UUID customer) {
    return database
        .sql("select id, total from bill where customer = ? order by id")
        .param(customer)
        .query(Bill.class)
        .list();
  }

  List<String> badTemplate() {
    return template.queryForList("select number from bill", String.class);
  }

  List<Bill> badRepository() {
    return bills.findAll();
  }
}
