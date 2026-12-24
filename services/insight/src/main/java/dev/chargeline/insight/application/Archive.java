package dev.chargeline.insight.application;

import dev.chargeline.insight.domain.ChainWalk;
import dev.chargeline.insight.domain.ChainWalk.Fault;
import dev.chargeline.insight.domain.ChainWalk.Finding;
import dev.chargeline.insight.domain.ChainWalk.Head;
import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.platform.core.AuditChain;
import dev.chargeline.platform.core.TenantContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class Archive {

  private static final Logger LOG = LoggerFactory.getLogger(Archive.class);

  private static final String STORE =
      """
      with moved as (
        update audit_archive_chain as chain set last_seq = head.seq, last_hash = decode(head.hash, 'hex')
          from jsonb_to_recordset(cast(? as jsonb)) as head (service text, seq bigint, hash text)
         where chain.tenant_id = ? and chain.service = head.service
      ), found as (
        insert into audit_finding (tenant_id, service, seq, fault)
        select ?, service, seq, fault
          from jsonb_to_recordset(cast(? as jsonb)) as finding (service text, seq bigint, fault text)
        on conflict do nothing
      )
      insert into audit_archive
        (tenant_id, service, seq, id, actor_id, actor_kind, role, action, subject_type, subject_id,
         reason, source_ip, trace_id, before, after, at, prev_hash, hash)
      select "tenantId", service, seq, id, "actorId", "actorKind", role, action, "subjectType",
        "subjectId", reason, "sourceIp", "traceId", before, after, at,
        decode("prevHash", 'hex'), decode(hash, 'hex')
      from jsonb_to_recordset(cast(? as jsonb)) as entry (
        "tenantId" uuid, service text, seq bigint, id uuid, "actorId" text, "actorKind" text,
        role text, action text, "subjectType" text, "subjectId" text, reason text, "sourceIp" inet,
        "traceId" text, before jsonb, after jsonb, at timestamptz, "prevHash" text, hash text)
      on conflict do nothing
      """;

  private final JdbcClient database;
  private final MeterRegistry metrics;

  Archive(JdbcClient database, MeterRegistry metrics) {
    this.database = database;
    this.metrics = metrics;
    Arrays.stream(Fault.values()).forEach(this::counter);
  }

  public void keep(List<Recorded> arrived) {
    UUID tenant = TenantContext.require();
    Map<String, ChainWalk> walks =
        lock(tenant, arrived).stream().collect(Collectors.toMap(Head::service, ChainWalk::new));
    List<Finding> findings =
        arrived.stream()
            .map(entry -> walks.get(entry.service()).step(entry))
            .flatMap(Optional::stream)
            .toList();
    database
        .sql(STORE)
        .params(
            Rows.JSON.writeValueAsString(walks.values().stream().map(ChainWalk::head).toList()),
            tenant,
            tenant,
            Rows.JSON.writeValueAsString(findings),
            Rows.JSON.writeValueAsString(arrived))
        .update();
    findings.forEach(finding -> report(tenant, finding));
  }

  private List<Head> lock(UUID tenant, List<Recorded> arrived) {
    String[] services = arrived.stream().map(Recorded::service).distinct().toArray(String[]::new);
    return database
        .sql(
            """
            insert into audit_archive_chain as chain (tenant_id, service, last_seq, last_hash)
            select ?, service, 0, ? from unnest(?) as service order by service
            on conflict (tenant_id, service) do update set last_seq = chain.last_seq
            returning service, last_seq as seq, encode(last_hash, 'hex') as hash
            """)
        .params(tenant, AuditChain.start(), services)
        .query(Head.class)
        .list();
  }

  private Counter counter(Fault fault) {
    return metrics.counter("cl.audit.findings", "fault", fault.name());
  }

  private void report(UUID tenant, Finding finding) {
    counter(finding.fault()).increment();
    LOG.error(
        "the audit chain of {} for operator {} is broken at {}: {}",
        finding.service(),
        tenant,
        finding.seq(),
        finding.fault());
  }
}
