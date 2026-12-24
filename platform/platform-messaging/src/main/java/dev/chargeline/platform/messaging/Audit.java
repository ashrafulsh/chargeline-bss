package dev.chargeline.platform.messaging;

import dev.chargeline.platform.core.AuditChain;
import dev.chargeline.platform.core.AuditEntry;
import dev.chargeline.platform.core.CanonicalJson;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import dev.chargeline.platform.web.Caller;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class Audit {

  public static final EventTopic TOPIC = EventTopic.kept("platform.audit.v1", Duration.ofDays(30));
  public static final String RECORDED = "audit.recorded";

  private static final int LARGEST_VALUES = 32 * 1024;
  private static final int KEPT_OF_LARGER = 16_000;
  private static final int MASK_BYTES = 8;
  private static final String MAC = "HmacSHA256";
  private static final HexFormat HEX = HexFormat.of();

  private static final String LOCK =
      """
      insert into audit_chain as chain (tenant_id, last_seq, last_hash)
      values (?, 0, ?)
      on conflict (tenant_id) do update set last_seq = chain.last_seq
      returning last_seq, last_hash, clock_timestamp() as now, host(cast(? as inet)) as address
      """;
  private static final String APPEND =
      """
      with moved as (
        update audit_chain set last_seq = ?, last_hash = ? where tenant_id = ?
      )
      insert into audit_entry
        (tenant_id, seq, id, actor_id, actor_kind, role, action, subject_type, subject_id, reason,
         source_ip, trace_id, before, after, at, prev_hash, hash)
      select "tenantId", seq, id, "actorId", "actorKind", role, action, "subjectType", "subjectId",
        reason, "sourceIp", "traceId", before, after, at,
        decode("prevHash", 'hex'), decode(hash, 'hex')
      from jsonb_to_recordset(cast(? as jsonb)) as entry (
        "tenantId" uuid, seq bigint, id uuid, "actorId" text, "actorKind" text, role text,
        action text, "subjectType" text, "subjectId" text, reason text, "sourceIp" inet,
        "traceId" text, before jsonb, after jsonb, at timestamptz, "prevHash" text, hash text)
      """;

  private record Head(long seq, byte[] hash, Instant now, String address) {}

  private final String service;
  private final SecretKeySpec key;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Outbox outbox;
  private final Clock clock;

  Audit(
      String service,
      String key,
      JdbcClient database,
      TransactionTemplate transaction,
      Outbox outbox,
      Clock clock) {
    this.service = service;
    this.key = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), MAC);
    this.database = database;
    this.transaction = transaction;
    this.outbox = outbox;
    this.clock = clock;
  }

  public void record(Change change) {
    record(List.of(change));
  }

  public void record(List<Change> changes) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("an entry is written in the transaction of its change");
    }
    if (changes.isEmpty()) {
      return;
    }
    UUID tenant = TenantContext.require();
    Caller caller =
        Caller.current()
            .orElseGet(() -> new Caller(service, Caller.Kind.SERVICE, null, null, null));
    Head head = lock(tenant, caller.address());
    List<Map<String, Object>> entries = new ArrayList<>(changes.size());
    long seq = head.seq();
    byte[] hash = head.hash();
    for (Change change : changes) {
      seq++;
      AuditEntry entry = entry(tenant, seq, caller, head, change);
      Map<String, Object> fields = entry.fields();
      fields.put("service", service);
      fields.put("prevHash", HEX.formatHex(hash));
      hash = AuditChain.next(hash, entry);
      fields.put("hash", HEX.formatHex(hash));
      entries.add(fields);
    }
    database
        .sql(APPEND)
        .params(seq, hash, tenant, Envelope.JSON.writeValueAsString(entries))
        .update();
    outbox.publish(
        TOPIC,
        entries.stream().map(entry -> new Message(tenant.toString(), RECORDED, 1, entry)).toList());
  }

  public void recordAlone(Change change) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("an entry on its own is not part of another transaction");
    }
    transaction.executeWithoutResult(status -> record(change));
  }

  private Head lock(UUID tenant, String address) {
    return database
        .sql(LOCK)
        .params(tenant, AuditChain.start(), literal(address))
        .query(
            (row, number) ->
                new Head(
                    row.getLong("last_seq"),
                    row.getBytes("last_hash"),
                    row.getObject("now", OffsetDateTime.class).toInstant(),
                    row.getString("address")))
        .single();
  }

  private static String literal(String address) {
    if (address == null) {
      return null;
    }
    try {
      return InetAddress.ofLiteral(address.split("%", 2)[0]).getHostAddress();
    } catch (IllegalArgumentException noAddress) {
      return null;
    }
  }

  private AuditEntry entry(UUID tenant, long seq, Caller caller, Head head, Change change) {
    Map<String, Object> before = shown(tenant, change.before());
    Map<String, Object> after = shown(tenant, change.after());
    Map<String, Object> same = new HashMap<>(before);
    same.entrySet()
        .removeIf(
            field -> !Objects.equals(text(field.getValue()), text(after.get(field.getKey()))));
    before.keySet().removeAll(same.keySet());
    after.keySet().removeAll(same.keySet());
    return new AuditEntry(
        tenant,
        seq,
        Uuid7.at(clock.instant()),
        caller.id(),
        caller.kind().name(),
        caller.role(),
        change.action(),
        change.subjectType(),
        change.subjectId(),
        change.reason(),
        head.address(),
        MDC.get("traceId"),
        limited(before),
        limited(after),
        head.now());
  }

  private static String text(Object value) {
    return CanonicalJson.of(value);
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> shown(UUID tenant, Map<String, ?> values) {
    Map<String, Object> shown = new HashMap<>();
    if (values != null) {
      values.forEach(
          (name, value) ->
              shown.put(
                  name,
                  value instanceof Change.Secret secret ? masked(tenant, name, secret) : value));
    }
    return Envelope.JSON.readValue(Envelope.JSON.writeValueAsString(shown), HashMap.class);
  }

  private String masked(UUID tenant, String name, Change.Secret secret) {
    if (secret.value() == null) {
      return null;
    }
    try {
      Mac mac = Mac.getInstance(MAC);
      mac.init(key);
      byte[] tag =
          mac.doFinal(
              (tenant + "\n" + name + "\n" + secret.value()).getBytes(StandardCharsets.UTF_8));
      return secret + " " + HEX.formatHex(tag, 0, MASK_BYTES);
    } catch (NoSuchAlgorithmException | InvalidKeyException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private static Map<String, Object> limited(Map<String, Object> values) {
    if (values.isEmpty()) {
      return null;
    }
    byte[] text = text(values).getBytes(StandardCharsets.UTF_8);
    if (text.length <= LARGEST_VALUES) {
      return values;
    }
    int end = KEPT_OF_LARGER;
    while ((text[end] & 0xC0) == 0x80) {
      end--;
    }
    return Map.of(
        "cut",
        new String(text, 0, end, StandardCharsets.UTF_8),
        "bytes",
        text.length,
        "sha256",
        HEX.formatHex(AuditChain.sha256().digest(text)));
  }
}
