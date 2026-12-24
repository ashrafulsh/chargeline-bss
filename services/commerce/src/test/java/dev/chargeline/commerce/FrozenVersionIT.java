package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FrozenVersionIT extends CatalogTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "update offering_price set price_per_step = 1 where offering_version_id = ?",
        "delete from offering_price where offering_version_id = ?",
        "update offering_price set offering_version_id = uuidv7() where offering_version_id = ?",
        "update offering_allowance set amount = 1 where offering_version_id = ?",
        "delete from offering_allowance where offering_version_id = ?",
        "update offering_version set name = 'Other' where id = ?",
        "update offering_version set sellable_from = now() where id = ?",
        "update offering_version set state = 'DRAFT' where id = ?",
        "update offering_version set state = 'RETIRED', retired_at = now(), name = 'x' where id = ?",
        "delete from offering_version where id = ?",
        """
        insert into offering_price
          (id, tenant_id, offering_version_id, kind, price_per_step, currency, tax_category)
        select uuidv7(), tenant_id, id, 'ONE_TIME', 1, 'EUR', 'DEMO-STD'
          from offering_version where id = ?
        """
      })
  void nothingOfAPublishedVersionCanBeChangedInTheDatabase(String change) {
    UUID version = UUID.fromString(published("LK-POST-20", terms("20.00")).id());

    assertThatThrownBy(() -> run(change, version)).hasMessageContaining("version is frozen");
  }

  @Test
  void anEndCanOnlyComeEarlier() {
    Answer first = published("LK-POST-20", terms("20.00"));
    publish(save(nextDraft(first), terms("21.00")));
    UUID version = UUID.fromString(first.id());

    assertThatThrownBy(
            () ->
                run("update offering_version set sellable_to = '2099-01-01' where id = ?", version))
        .hasMessageContaining("version is frozen");
    assertThatThrownBy(
            () -> run("update offering_version set sellable_to = null where id = ?", version))
        .hasMessageContaining("version is frozen");
  }

  @Test
  void aRetiredVersionStaysAsItIs() {
    Answer retired = retire(published("LK-POST-20", terms("20.00")));

    assertThatThrownBy(
            () ->
                run(
                    """
                    update offering_version set state = 'PUBLISHED', retired_at = null where id = ?
                    """,
                    UUID.fromString(retired.id())))
        .hasMessageContaining("version is frozen");
  }

  @Test
  void aDraftIsFree() {
    UUID draft = UUID.fromString(save(create("LK-POST-20"), terms("20.00")).id());

    assertThat(
            run(
                "update offering_price set price_per_step = 1 where offering_version_id = ?",
                draft))
        .isEqualTo(3);
  }

  private int run(String change, UUID version) {
    return inside(() -> database.sql(change).param(version).update());
  }
}
