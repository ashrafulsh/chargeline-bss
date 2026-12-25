package dev.chargeline.commerce.application;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import dev.chargeline.commerce.application.Catalog.Listed;
import dev.chargeline.commerce.application.Catalog.Summary;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.OfferKind;
import dev.chargeline.commerce.domain.OfferRules.Surroundings;
import dev.chargeline.commerce.domain.OfferTerms;
import dev.chargeline.commerce.domain.OfferVersion;
import dev.chargeline.commerce.domain.OfferVersion.Sale;
import dev.chargeline.commerce.domain.OfferVersion.State;
import dev.chargeline.commerce.domain.SalesChannel;
import dev.chargeline.platform.core.TenantContext;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
class OfferTable {

  static final JsonMapper JSON =
      JsonMapper.builder()
          .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
          .withConfigOverride(
              BigDecimal.class,
              amount -> amount.setFormat(JsonFormat.Value.forShape(JsonFormat.Shape.STRING)))
          .changeDefaultPropertyInclusion(
              ignored -> JsonInclude.Value.construct(Include.NON_NULL, Include.NON_NULL))
          .build();

  private static final int NEWEST_VERSIONS = 100;

  private static final String WHOLE_VERSION =
      """
      jsonb_build_object(
        'id', v.id, 'offeringId', v.offering_id, 'code', o.code, 'kind', o.kind,
        'number', v.version_no, 'state', v.state, 'revision', v.row_version, 'currency', t.currency,
        'sellableTo', v.sellable_to, 'publishedBy', v.published_by, 'publishedAt', v.published_at,
        'retiredAt', v.retired_at,
        'terms', jsonb_build_object(
          'name', v.name, 'description', v.description, 'speedProfile', v.speed_profile,
          'sellableFrom', v.sellable_from, 'channels', to_jsonb(v.channels),
          'segments', to_jsonb(v.segments), 'requiresCodes', to_jsonb(v.requires_codes),
          'monthlyPrice', (
            select jsonb_build_object(
                     'amount', trim_scale(p.price_per_step), 'taxCategory', p.tax_category)
              from offering_price p
             where p.tenant_id = v.tenant_id and p.offering_version_id = v.id
               and p.kind = 'RECURRING'),
          'oneTimePrice', (
            select jsonb_build_object(
                     'amount', trim_scale(p.price_per_step), 'taxCategory', p.tax_category)
              from offering_price p
             where p.tenant_id = v.tenant_id and p.offering_version_id = v.id
               and p.kind = 'ONE_TIME'),
          'usagePrices', (
            select coalesce(jsonb_agg(jsonb_build_object(
                     'ratingGroup', p.rating_group, 'amount', trim_scale(p.price_per_step),
                     'stepUnits', p.step_units, 'minimumUnits', p.minimum_units,
                     'taxCategory', p.tax_category) order by p.rating_group), '[]')
              from offering_price p
             where p.tenant_id = v.tenant_id and p.offering_version_id = v.id
               and p.kind = 'USAGE'),
          'allowances', (
            select coalesce(jsonb_agg(jsonb_build_object(
                     'ratingGroups', to_jsonb(a.rating_groups), 'amount', cast(a.amount as bigint),
                     'shareable', a.shareable, 'stopWhenEmpty', a.stop_when_empty)
                     order by a.position), '[]')
              from offering_allowance a
             where a.tenant_id = v.tenant_id and a.offering_version_id = v.id)))
      """;
  private static final String FROM_VERSION =
      """
       from offering_version v
       join product_offering o on o.tenant_id = v.tenant_id and o.id = v.offering_id
       join tenant t on t.id = v.tenant_id
      """;

  private final JdbcClient database;

  OfferTable(JdbcClient database) {
    this.database = database;
  }

  List<Listed> page(State state, String after, int size, Instant now) {
    return database
        .sql(
            """
            select o.id, o.code, o.kind, t.currency, s.name, s.state, s.sellable_from, s.sellable_to,
                   d.waiting and s.state <> 'DRAFT' as draft_waiting,
                   (select trim_scale(p.price_per_step)
                      from offering_price p
                     where p.tenant_id = o.tenant_id and p.offering_version_id = s.id
                       and p.kind = 'RECURRING') as monthly_price
              from product_offering o
              join tenant t on t.id = o.tenant_id
              cross join lateral (
                select coalesce(bool_or(v.state = 'DRAFT'), false) as waiting,
                       coalesce(bool_or(v.state = 'PUBLISHED'), false) as published
                  from offering_version v
                 where v.tenant_id = o.tenant_id and v.offering_id = o.id) d
              join lateral (
                select v.id, v.name, v.state, v.sellable_from, v.sellable_to
                  from offering_version v
                 where v.tenant_id = o.tenant_id and v.offering_id = o.id
                 order by case
                            when v.state = 'PUBLISHED' and v.sellable_from <= :now
                             and (v.sellable_to is null or v.sellable_to > :now) then 0
                            when v.state = 'PUBLISHED' then 1
                            when v.state = 'DRAFT' then 2
                            else 3
                          end, v.version_no desc
                 limit 1) s on true
             where o.code > :after
               and case cast(:state as text)
                     when 'PUBLISHED' then d.published
                     when 'DRAFT' then d.waiting
                     when 'RETIRED' then not d.published and not d.waiting
                     else true
                   end
             order by o.code
             limit :size
            """)
        .param("now", Timestamp.from(now))
        .param("after", after == null ? "" : after)
        .param("state", state == null ? null : state.name())
        .param("size", size)
        .query(
            (row, number) ->
                new Listed(
                    row.getObject("id", UUID.class),
                    row.getString("code"),
                    OfferKind.valueOf(row.getString("kind")),
                    row.getString("currency"),
                    row.getString("name"),
                    row.getBigDecimal("monthly_price"),
                    State.valueOf(row.getString("state")),
                    sale(row, now),
                    instant(row, "sellable_from"),
                    row.getBoolean("draft_waiting")))
        .list();
  }

  List<Summary> history(UUID offering, Instant now) {
    return database
        .sql(
            """
            select o.code, o.kind, v.id, v.version_no, v.state, v.name, v.sellable_from, v.sellable_to
              from product_offering o
              join offering_version v on v.tenant_id = o.tenant_id and v.offering_id = o.id
             where o.id = ?
             order by v.version_no desc
             limit ?
            """)
        .params(offering, NEWEST_VERSIONS)
        .query(
            (row, number) ->
                new Summary(
                    row.getString("code"),
                    OfferKind.valueOf(row.getString("kind")),
                    row.getObject("id", UUID.class),
                    row.getInt("version_no"),
                    State.valueOf(row.getString("state")),
                    sale(row, now),
                    row.getString("name"),
                    instant(row, "sellable_from"),
                    instant(row, "sellable_to")))
        .list();
  }

  int usersOf(UUID offeringVersion, Instant now) {
    return database
        .sql(
            """
            select count(distinct subscription_id) from subscription_item
             where offering_version_id = :version and from_at <= :now
               and (to_at is null or to_at > :now)
            """)
        .param("version", offeringVersion)
        .param("now", Timestamp.from(now))
        .query(Integer.class)
        .single();
  }

  Optional<OfferVersion> version(UUID id) {
    return database
        .sql("select " + WHOLE_VERSION + FROM_VERSION + " where v.id = ?")
        .param(id)
        .query(String.class)
        .optional()
        .map(OfferTable::version);
  }

  List<OfferVersion> versions(Collection<UUID> ids) {
    return database
        .sql(
            "select "
                + WHOLE_VERSION
                + FROM_VERSION
                + " where v.id = any (array("
                + "select cast(jsonb_array_elements_text(cast(? as jsonb)) as uuid)))")
        .param(JSON.writeValueAsString(ids))
        .query(String.class)
        .list()
        .stream()
        .map(OfferTable::version)
        .toList();
  }

  Optional<OfferVersion> newestVersion(UUID offering) {
    return database
        .sql(
            "select "
                + WHOLE_VERSION
                + FROM_VERSION
                + " where v.offering_id = ? order by v.version_no desc limit 1")
        .param(offering)
        .query(String.class)
        .optional()
        .map(OfferTable::version);
  }

  Optional<OfferVersion> versionToChange(UUID id) {
    return database
        .sql("select id from offering_version where id = ? for update")
        .param(id)
        .query(UUID.class)
        .optional()
        .flatMap(this::version);
  }

  Surroundings surroundings(OfferVersion draft, Instant now, Set<String> taxCategories) {
    return database
        .sql(
            """
            select (select max(v.sellable_from)
                      from offering_version v
                     where v.offering_id = :offering and v.state = 'PUBLISHED') as newest_start,
                   (select coalesce(jsonb_agg(o.code), '[]')
                      from product_offering o
                     where o.code in (
                             select jsonb_array_elements_text(cast(:codes as jsonb)))
                       and exists (
                             select 1
                               from offering_version v
                              where v.tenant_id = o.tenant_id and v.offering_id = o.id
                                and v.state = 'PUBLISHED')) as published_codes
            """)
        .param("offering", draft.offeringId())
        .param("codes", JSON.writeValueAsString(draft.terms().requiresCodes()))
        .query(
            (row, number) ->
                new Surroundings(
                    now,
                    draft.currencyDigits(),
                    instant(row, "newest_start"),
                    Set.of(JSON.readValue(row.getString("published_codes"), String[].class)),
                    taxCategories))
        .single();
  }

  boolean insertOffering(UUID id, String code, OfferKind kind) {
    return database
            .sql(
                """
                insert into product_offering (id, tenant_id, code, kind)
                values (?, ?, ?, ?)
                on conflict (tenant_id, code) do nothing
                """)
            .params(id, TenantContext.require(), code, kind.name())
            .update()
        == 1;
  }

  boolean insertDraft(UUID id, UUID offering, int number, OfferKind kind, OfferTerms terms) {
    int added =
        database
            .sql(
                """
                insert into offering_version
                  (id, tenant_id, offering_id, version_no, name, description, speed_profile,
                   sellable_from, channels, segments, requires_codes)
                select ?, ?, ?, ?, j ->> 'name', j ->> 'description', j ->> 'speedProfile',
                       cast(j ->> 'sellableFrom' as timestamptz),
                       array(select jsonb_array_elements_text(j -> 'channels')),
                       array(select jsonb_array_elements_text(j -> 'segments')),
                       array(select jsonb_array_elements_text(j -> 'requiresCodes'))
                  from (select cast(? as jsonb) as j) terms
                on conflict do nothing
                """)
            .params(id, TenantContext.require(), offering, number, JSON.writeValueAsString(terms))
            .update();
    if (added == 1) {
      insertPrices(id, kind, terms);
    }
    return added == 1;
  }

  void save(OfferVersion draft, OfferTerms terms) {
    database
        .sql(
            """
            with old_prices as (
              delete from offering_price where offering_version_id = :id
            ), old_allowances as (
              delete from offering_allowance where offering_version_id = :id
            )
            update offering_version
               set row_version = row_version + 1, name = j ->> 'name',
                   description = j ->> 'description', speed_profile = j ->> 'speedProfile',
                   sellable_from = cast(j ->> 'sellableFrom' as timestamptz),
                   channels = array(select jsonb_array_elements_text(j -> 'channels')),
                   segments = array(select jsonb_array_elements_text(j -> 'segments')),
                   requires_codes = array(select jsonb_array_elements_text(j -> 'requiresCodes'))
              from (select cast(:terms as jsonb) as j) terms
             where id = :id
            """)
        .param("id", draft.id())
        .param("terms", JSON.writeValueAsString(terms))
        .update();
    insertPrices(draft.id(), draft.kind(), terms);
  }

  private void insertPrices(UUID version, OfferKind kind, OfferTerms terms) {
    database
        .sql(
            """
            with prices as (
              insert into offering_price
                (id, tenant_id, offering_version_id, kind, rating_group, unit, price_per_step,
                 step_units, minimum_units, currency, tax_category)
              select uuidv7(), t.id, :version, kind, "ratingGroup", unit, "pricePerStep",
                     "stepUnits", "minimumUnits", t.currency, "taxCategory"
                from jsonb_to_recordset(cast(:prices as jsonb)) as price (
                       kind text, "ratingGroup" int, unit text, "pricePerStep" numeric,
                       "stepUnits" bigint, "minimumUnits" bigint, "taxCategory" text)
                join tenant t on t.id = :tenant
            )
            insert into offering_allowance
              (id, tenant_id, offering_version_id, position, rating_groups, unit, amount, validity,
               priority, shareable, stop_when_empty)
            select uuidv7(), :tenant, :version, position, "ratingGroups", unit, amount, validity,
                   priority, shareable, "stopWhenEmpty"
              from rows from (
                     jsonb_to_recordset(cast(:grants as jsonb)) as (
                       "ratingGroups" int[], unit text, amount numeric, validity text,
                       priority int, shareable boolean, "stopWhenEmpty" boolean)
                   ) with ordinality as allowance (
                     "ratingGroups", unit, amount, validity, priority, shareable, "stopWhenEmpty",
                     position)
            """)
        .param("tenant", TenantContext.require())
        .param("version", version)
        .param("prices", JSON.writeValueAsString(OfferVersion.pricesOf(terms)))
        .param("grants", JSON.writeValueAsString(OfferVersion.grantsOf(kind, terms)))
        .update();
  }

  void publish(OfferVersion draft, Instant start, String publisher, Instant now) {
    database
        .sql(
            """
            with followed as (
              update offering_version
                 set sellable_to = :start, row_version = row_version + 1
               where offering_id = :offering and state = 'PUBLISHED'
                 and (sellable_to is null or sellable_to > :start)
            )
            update offering_version
               set state = 'PUBLISHED', sellable_from = :start, published_by = :publisher,
                   published_at = :now, row_version = row_version + 1
             where id = :id
            """)
        .param("start", Timestamp.from(start))
        .param("offering", draft.offeringId())
        .param("publisher", publisher)
        .param("now", Timestamp.from(now))
        .param("id", draft.id())
        .update();
  }

  void retire(UUID id, Instant now) {
    database
        .sql(
            """
            update offering_version
               set state = 'RETIRED', retired_at = ?, row_version = row_version + 1
             where id = ?
            """)
        .params(Timestamp.from(now), id)
        .update();
  }

  void delete(OfferVersion draft) {
    database.sql("delete from offering_version where id = ?").param(draft.id()).update();
    database
        .sql(
            """
            delete from product_offering o
             where o.id = ?
               and not exists (
                     select 1 from offering_version v
                      where v.tenant_id = o.tenant_id and v.offering_id = o.id)
            """)
        .param(draft.offeringId())
        .update();
  }

  Shelf sellable(
      SalesChannel channel, CustomerSegment segment, Instant at, String after, int size) {
    List<ShelfRow> rows =
        database
            .sql(
                """
                select t.currency, b.until, s.version
                  from tenant t
                  cross join lateral (
                    select least(min(v.sellable_from) filter (where v.sellable_from > :at),
                                 min(v.sellable_to) filter (where v.sellable_to > :at)) as until
                      from offering_version v
                     where v.tenant_id = t.id and v.state = 'PUBLISHED') b
                  left join lateral (
                    select o.code, %s as version
                      from offering_version v
                      join product_offering o on o.tenant_id = v.tenant_id and o.id = v.offering_id
                     where v.tenant_id = t.id and v.state = 'PUBLISHED' and v.sellable_from <= :at
                       and (v.sellable_to is null or v.sellable_to > :at)
                       and :channel = any(v.channels) and :segment = any(v.segments)
                       and o.code > :after
                     order by o.code
                     limit :size) s on true
                 where t.id = :tenant
                 order by s.code
                """
                    .formatted(WHOLE_VERSION))
            .param("at", Timestamp.from(at))
            .param("channel", channel.name())
            .param("segment", segment.name())
            .param("after", after == null ? "" : after)
            .param("size", size)
            .param("tenant", TenantContext.require())
            .query(
                (row, number) ->
                    new ShelfRow(
                        row.getString("currency"), instant(row, "until"), row.getString("version")))
            .list();
    return new Shelf(
        at,
        rows.getFirst().until(),
        rows.getFirst().currency(),
        rows.stream()
            .filter(row -> row.version() != null)
            .map(row -> version(row.version()))
            .toList());
  }

  private record ShelfRow(String currency, Instant until, String version) {}

  private static OfferVersion version(String json) {
    return JSON.readValue(json, OfferVersion.class);
  }

  private static Sale sale(ResultSet row, Instant now) throws SQLException {
    return Sale.of(
        State.valueOf(row.getString("state")),
        instant(row, "sellable_from"),
        instant(row, "sellable_to"),
        now);
  }

  private static Instant instant(ResultSet row, String column) throws SQLException {
    Timestamp time = row.getTimestamp(column);
    return time == null ? null : time.toInstant();
  }
}
