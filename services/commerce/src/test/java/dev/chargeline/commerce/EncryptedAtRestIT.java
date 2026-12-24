package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.node.ObjectNode;

class EncryptedAtRestIT extends CustomerTest {

  private static final List<String> PRIVATE =
      List.of(
          "mira@example.com",
          "1990-04-12",
          "L01X00T47",
          "+999 777 0142",
          "+9997770142",
          "Harbour Lane",
          "QX-20457-ZV");

  @Test
  void noTableHoldsAPrivateValueInClear() {
    ObjectNode wanted = mira();
    ((ObjectNode) wanted.at("/contacts/1")).put("value", "+999 777 0142");
    ((ObjectNode) wanted.at("/contacts/2/address")).put("postalCode", "QX-20457-ZV");
    Answer mira = customer(wanted);
    changeCustomer(mira, "{\"documentNumber\":\"L01X00T47-2\",\"birthDate\":\"1990-04-12\"}");
    agent(
        HttpMethod.POST,
        CUSTOMERS + "/" + mira.id() + "/contacts",
        null,
        contact("EMAIL", "second.mira@example.com"));

    List<String> tables =
        owner()
            .queryForList(
                """
                select c.relname from pg_class c
                 where c.relnamespace = 'public'::regnamespace and c.relkind = 'r'
                """,
                String.class);
    assertThat(tables).contains("customer", "contact_point", "audit_entry", "idempotency_record");

    for (String table : tables) {
      String dump =
          String.join(
              "\n",
              owner()
                  .queryForList(
                      "select replace(t::text, '\\', '') from " + table + " t", String.class));
      assertThat(PRIVATE)
          .as(table)
          .noneMatch(value -> dump.toLowerCase().contains(value.toLowerCase()))
          .noneMatch(value -> dump.contains(hex(value)));
    }
  }

  @Test
  void aValueMovedToAnotherCustomerCannotBeReadAndTheRestOfThePageWorks() {
    Answer mira = customer(mira());
    Answer tobias = customer(person("Tobias Wren").put("birthDate", "1984-09-30"));
    owner()
        .update(
            """
            update customer set birth_date_enc = (select birth_date_enc from customer where id = ?)
             where id = ?
            """,
            UUID.fromString(mira.id()),
            UUID.fromString(tobias.id()));

    Answer page = customer(tobias.id());

    assertThat(page.status()).isEqualTo(200);
    assertThat(page.body().get("birthDate").asString()).isEqualTo("UNREADABLE");
    assertThat(page.body().get("name").asString()).isEqualTo("Tobias Wren");
    Answer refused =
        supervisor(
            HttpMethod.POST,
            CUSTOMERS + "/" + tobias.id() + "/reveal",
            null,
            changes("{\"field\":\"BIRTH_DATE\",\"reason\":\"IDENTITY_CHECK\"}"));
    assertThat(refused.status()).isEqualTo(503);
    assertThat(refused.problem()).isEqualTo("field.unreadable");
  }

  @Test
  void theErrorOfAUniqueViolationDoesNotShowAnAddress() {
    String login = "mira@example.com";
    UUID first = UUID.fromString(customer(person("One")).id());
    UUID second = UUID.fromString(customer(person("Two")).id());
    owner().update("update customer set login_subject = ? where id = ?", login, first);

    assertThat(
            org.assertj.core.api.Assertions.catchThrowable(
                () ->
                    inside(
                        () ->
                            database
                                .sql("update customer set login_subject = ? where id = ?")
                                .params(login, second)
                                .update())))
        .hasMessageNotContaining(login)
        .hasRootCauseMessage(
            "ERROR: duplicate key value violates unique constraint \"customer_login_subject_key\"");
  }

  private static String hex(String value) {
    return java.util.HexFormat.of()
        .formatHex(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }
}
