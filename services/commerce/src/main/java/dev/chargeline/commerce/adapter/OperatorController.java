package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.Operator;
import dev.chargeline.commerce.adapter.generated.OperatorApi;
import dev.chargeline.platform.core.SignedInIsEnough;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class OperatorController implements OperatorApi {

  private final JdbcClient database;

  OperatorController(JdbcClient database) {
    this.database = database;
  }

  @Override
  @SignedInIsEnough
  public ResponseEntity<Operator> ownOperator() {
    return ResponseEntity.ok(
        database
            .sql("select slug, name, currency, zone from tenant where id = ?")
            .param(TenantContext.require())
            .query(
                (row, number) ->
                    new Operator(
                        row.getString("slug"),
                        row.getString("name"),
                        row.getString("currency"),
                        row.getString("zone")))
            .single());
  }
}
