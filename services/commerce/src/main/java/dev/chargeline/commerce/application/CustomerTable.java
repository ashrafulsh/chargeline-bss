package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.CustomerKind;
import dev.chargeline.commerce.domain.CustomerRefused.Match;
import dev.chargeline.commerce.domain.CustomerRefused.Same;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.CustomerState;
import dev.chargeline.platform.core.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class CustomerTable {

  record Sealed(
      String name,
      CustomerSegment segment,
      UUID parentId,
      byte[] birthDate,
      byte[] document,
      byte[] documentToken) {}

  record SealedContact(UUID id, String kind, String value, String token, boolean primary) {}

  record Above(CustomerKind kind, CustomerState state, boolean circle, int levels) {}

  private static final HexFormat HEX = HexFormat.of();
  private static final UUID BEFORE_ALL = new UUID(0, 0);
  private static final int MOST_MATCHES = 10;

  private static final String WHOLE_CUSTOMER =
      """
      select jsonb_build_object(
        'id', c.id, 'version', c.row_version, 'kind', c.kind, 'name', c.display_name,
        'segment', c.segment, 'state', c.state, 'parentId', c.parent_id,
        'parentName', p.display_name, 'birthDate', translate(encode(c.birth_date_enc, 'base64'), E'\\n', ''),
        'document', translate(encode(c.document_enc, 'base64'), E'\\n', ''),
        'documentToken', encode(c.document_token, 'base64'),
        'createdAt', c.created_at, 'closedAt', c.closed_at, 'erasedAt', c.erased_at,
        'contacts', (
          select coalesce(jsonb_agg(jsonb_build_object(
                   'id', k.id, 'kind', k.kind,
                   'value', translate(encode(k.value_enc, 'base64'), E'\\n', ''),
                   'primary', k.is_primary, 'verifiedAt', k.verified_at)
                   order by case k.kind when 'EMAIL' then 1 when 'PHONE' then 2 else 3 end,
                            not k.is_primary, k.created_at, k.id), '[]')
            from contact_point k
           where k.tenant_id = c.tenant_id and k.customer_id = c.id),
        'accounts', (
          select coalesce(jsonb_agg(%s order by a.number), '[]')
            from billing_account a
           where a.tenant_id = c.tenant_id and a.customer_id = c.id))
        from customer c
        left join customer p on p.tenant_id = c.tenant_id and p.id = c.parent_id
       where c.id = ?
      """
          .formatted(AccountTable.WHOLE_ACCOUNT);

  private final JdbcClient database;

  CustomerTable(JdbcClient database) {
    this.database = database;
  }

  List<Customers.Listed> byName(String beginning, String kind, UUID after, int size) {
    return database
        .sql(
            """
            select c.id as mark, c.id, c.kind, c.display_name, c.state, a.number, a.accounts
              from customer c
              cross join lateral (
                select min(b.number) as number, count(*) as accounts
                  from billing_account b
                 where b.tenant_id = c.tenant_id and b.customer_id = c.id) a
             where c.name_key >= lower(:beginning)
               and c.name_key < lower(:beginning) || chr(1114111)
               and (c.name_key, c.id)
                     > ((select coalesce(max(last.name_key), '') from customer last
                          where last.id = :after), :after)
               %s
             order by c.name_key, c.id
             limit :size
            """
                .formatted(only(kind)))
        .param("kind", kind)
        .param("beginning", beginning)
        .param("after", after == null ? BEFORE_ALL : after)
        .param("size", size)
        .query(CustomerTable::listed)
        .list();
  }

  List<Customers.Listed> byNumber(String beginning, String kind, UUID after, int size) {
    return database
        .sql(
            """
            select a.id as mark, c.id, c.kind, c.display_name, c.state, a.number, n.accounts
              from billing_account a
              join customer c on c.tenant_id = a.tenant_id and c.id = a.customer_id
              cross join lateral (
                select count(*) as accounts
                  from billing_account b
                 where b.tenant_id = c.tenant_id and b.customer_id = c.id) n
             where a.number >= upper(:beginning) and a.number < upper(:beginning) || ':'
               and a.number > (select coalesce(max(last.number), '')
                                 from billing_account last where last.id = :after)
               %s
             order by a.number
             limit :size
            """
                .formatted(only(kind)))
        .param("kind", kind)
        .param("beginning", beginning)
        .param("after", after == null ? BEFORE_ALL : after)
        .param("size", size)
        .query(CustomerTable::listed)
        .list();
  }

  Optional<CustomerRow> customer(UUID id) {
    return database
        .sql(WHOLE_CUSTOMER)
        .param(id)
        .query(String.class)
        .optional()
        .map(json -> OfferTable.JSON.readValue(json, CustomerRow.class));
  }

  Optional<CustomerRow> customerToChange(UUID id) {
    return database
        .sql("select id from customer where id = ? for no key update")
        .param(id)
        .query(UUID.class)
        .optional()
        .flatMap(this::customer);
  }

  List<Match> same(List<byte[]> emails, byte[] document) {
    return database
        .sql(
            """
            select distinct on (c.id) c.id, c.display_name, c.kind, c.state, m.same
              from (select k.customer_id as id, 'EMAIL' as same
                      from contact_point k
                     where k.kind = 'EMAIL'
                       and k.token = any (array(
                             select decode(token, 'hex')
                               from jsonb_array_elements_text(cast(:emails as jsonb)) as sought (token)))
                    union all
                    select d.id, 'DOCUMENT'
                      from customer d
                     where d.document_token = cast(:document as bytea)) m
              join customer c on c.id = m.id
             order by c.id desc, m.same
             limit :most
            """)
        .param(
            "emails",
            OfferTable.JSON.writeValueAsString(emails.stream().map(HEX::formatHex).toList()))
        .param("document", document)
        .param("most", MOST_MATCHES)
        .query(
            (row, number) ->
                new Match(
                    row.getObject("id", UUID.class),
                    row.getString("display_name"),
                    CustomerKind.valueOf(row.getString("kind")),
                    CustomerState.valueOf(row.getString("state")),
                    Same.valueOf(row.getString("same"))))
        .list();
  }

  void lockTheTree() {
    database
        .sql("select pg_advisory_xact_lock(hashtextextended(?, 0))")
        .param("customer tree " + TenantContext.require())
        .query((row, number) -> number)
        .single();
  }

  Above above(UUID child, UUID parent) {
    return database
        .sql(
            """
            with recursive up as (
              select c.id, c.parent_id, 1 as level from customer c where c.id = :parent
              union all
              select c.id, c.parent_id, up.level + 1
                from customer c join up on c.id = up.parent_id
               where up.level < 10
            ), down as (
              select cast(:child as uuid) as id, 1 as level
              union all
              select c.id, down.level + 1
                from customer c join down on c.parent_id = down.id
               where down.level < 10
            )
            select p.kind, p.state,
                   exists (select 1 from up where up.id = :child) as circle,
                   (select count(*) from up) + (select max(level) from down) as levels
              from (select 1) as one
              left join customer p on p.id = :parent
            """)
        .param("child", child)
        .param("parent", parent)
        .query(Above.class)
        .single();
  }

  void insert(
      UUID id, CustomerKind kind, Sealed values, List<SealedContact> contacts, Instant now) {
    database
        .sql(
            """
            with added as (
              insert into customer
                (id, tenant_id, kind, display_name, segment, parent_id, birth_date_enc,
                 document_enc, document_token, created_at)
              values (:id, :tenant, :kind, :name, :segment, :parent, :birthDate, :document,
                      :documentToken, :now)
            )
            insert into contact_point
              (id, tenant_id, customer_id, kind, value_enc, token, is_primary, created_at)
            select c.id, :tenant, :id, c.kind, decode(c.value, 'hex'), decode(c.token, 'hex'),
                   c.primary, :now
              from jsonb_to_recordset(cast(:contacts as jsonb)) as c (
                     id uuid, kind text, value text, token text, "primary" boolean)
            """)
        .param("id", id)
        .param("tenant", TenantContext.require())
        .param("kind", kind.name())
        .param("name", values.name())
        .param("segment", values.segment().name())
        .param("parent", values.parentId())
        .param("birthDate", values.birthDate())
        .param("document", values.document())
        .param("documentToken", values.documentToken())
        .param("contacts", OfferTable.JSON.writeValueAsString(contacts))
        .param("now", Timestamp.from(now))
        .update();
  }

  void save(UUID id, Sealed values, CustomerState state, Instant now) {
    database
        .sql(
            """
            update customer
               set row_version = row_version + 1, display_name = :name, segment = :segment,
                   parent_id = :parent, birth_date_enc = :birthDate, document_enc = :document,
                   document_token = :documentToken, state = :state,
                   closed_at = case when :state = 'CLOSED' then cast(:now as timestamptz) end
             where id = :id
            """)
        .param("name", values.name())
        .param("segment", values.segment().name())
        .param("parent", values.parentId())
        .param("birthDate", values.birthDate())
        .param("document", values.document())
        .param("documentToken", values.documentToken())
        .param("state", state.name())
        .param("now", Timestamp.from(now))
        .param("id", id)
        .update();
  }

  void erase(UUID id, String nameLeft, Instant now) {
    database
        .sql(
            """
            with contacts as (
              update contact_point set value_enc = null, token = null, verified_at = null
               where customer_id = :id
            )
            update customer
               set row_version = row_version + 1, display_name = :name, birth_date_enc = null,
                   document_enc = null, document_token = null, login_subject = null, erased_at = :now
             where id = :id
            """)
        .param("id", id)
        .param("name", nameLeft)
        .param("now", Timestamp.from(now))
        .update();
  }

  void addContact(UUID customer, SealedContact contact, Instant now) {
    database
        .sql(
            """
            with moved as (
              update customer set row_version = row_version + 1 where id = ?
            )
            insert into contact_point
              (id, tenant_id, customer_id, kind, value_enc, token, is_primary, created_at)
            values (?, ?, ?, ?, decode(?, 'hex'), decode(?, 'hex'), ?, ?)
            """)
        .params(
            customer,
            contact.id(),
            TenantContext.require(),
            customer,
            contact.kind(),
            contact.value(),
            contact.token(),
            contact.primary(),
            Timestamp.from(now))
        .update();
  }

  void deleteContact(UUID customer, UUID contact) {
    database
        .sql(
            """
            with moved as (
              update customer set row_version = row_version + 1 where id = ?
            )
            delete from contact_point where id = ?
            """)
        .params(customer, contact)
        .update();
  }

  void makePrimary(UUID customer, CustomerRow.Contact contact) {
    database
        .sql(
            """
            with moved as (
              update customer set row_version = row_version + 1 where id = ?
            )
            update contact_point set is_primary = false
             where customer_id = ? and kind = ? and is_primary
            """)
        .params(customer, customer, contact.kind().name())
        .update();
    database
        .sql("update contact_point set is_primary = true where id = ?")
        .param(contact.id())
        .update();
  }

  int revealsOfTheLastHour(String person) {
    return database
        .sql(
            """
            select count(*) from audit_entry
             where actor_id = ? and action = 'customer.reveal'
               and at > clock_timestamp() - interval '1 hour'
            """)
        .param(person)
        .query(Integer.class)
        .single();
  }

  private static String only(String kind) {
    return kind == null ? "" : "and c.kind = :kind";
  }

  private static Customers.Listed listed(ResultSet row, int number) throws SQLException {
    return new Customers.Listed(
        row.getObject("mark", UUID.class),
        row.getObject("id", UUID.class),
        CustomerKind.valueOf(row.getString("kind")),
        row.getString("display_name"),
        CustomerState.valueOf(row.getString("state")),
        row.getString("number"),
        row.getInt("accounts"));
  }
}
