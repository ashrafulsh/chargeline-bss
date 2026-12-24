package dev.chargeline.insight;

import dev.chargeline.insight.domain.Recorded;
import dev.chargeline.platform.core.AuditChain;
import dev.chargeline.platform.core.Uuid7;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class Chains {

  private Chains() {}

  public static List<Recorded> of(UUID tenant, String service, int length) {
    List<Recorded> chain = new ArrayList<>();
    byte[] hash = AuditChain.start();
    for (long seq = 1; seq <= length; seq++) {
      Recorded entry = signed(open(tenant, service, seq), hash);
      hash = HexFormat.of().parseHex(entry.hash());
      chain.add(entry);
    }
    return chain;
  }

  public static Recorded signed(Recorded open, byte[] previous) {
    return with(
        open,
        open.reason(),
        HexFormat.of().formatHex(previous),
        HexFormat.of().formatHex(AuditChain.next(previous, open.entry())));
  }

  public static Recorded withReason(Recorded entry, String reason) {
    return with(entry, reason, entry.prevHash(), entry.hash());
  }

  private static Recorded open(UUID tenant, String service, long seq) {
    Instant at = Instant.now().truncatedTo(ChronoUnit.MICROS);
    return new Recorded(
        service,
        tenant,
        seq,
        Uuid7.at(at),
        "admin.larkfield",
        "USER",
        "tenant-admin",
        "user.change",
        "user",
        "nadia." + seq,
        "asked for",
        "203.0.113.7",
        "4bf92f3577b34da6a3ce929d0e0e4736",
        Map.of("lastName", "Brook", "price", new BigDecimal("10.50")),
        Map.of("lastName", "Brooks \"ö\"\n", "price", new BigDecimal("0.000001")),
        at,
        null,
        null);
  }

  private static Recorded with(Recorded entry, String reason, String prevHash, String hash) {
    return new Recorded(
        entry.service(),
        entry.tenantId(),
        entry.seq(),
        entry.id(),
        entry.actorId(),
        entry.actorKind(),
        entry.role(),
        entry.action(),
        entry.subjectType(),
        entry.subjectId(),
        reason,
        entry.sourceIp(),
        entry.traceId(),
        entry.before(),
        entry.after(),
        entry.at(),
        prevHash,
        hash);
  }
}
