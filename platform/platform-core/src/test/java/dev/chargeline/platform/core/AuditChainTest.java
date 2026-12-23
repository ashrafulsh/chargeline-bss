package dev.chargeline.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditChainTest {

  private static final UUID LARKFIELD = UUID.fromString("0197a000-0000-7000-8000-00000000000a");

  private static final AuditEntry CREATED =
      new AuditEntry(
          LARKFIELD,
          1,
          UUID.fromString("0197a000-0000-7000-8000-000000000001"),
          "admin.larkfield",
          "USER",
          "tenant-admin",
          "user.create",
          "user",
          "nadia.agent",
          null,
          "10.0.0.7",
          "4bf92f3577b34da6a3ce929d0e0e4736",
          null,
          fields("roles", List.of("agent", "auditor"), "firstName", "Zoë", "enabled", true),
          Instant.parse("2026-12-24T09:15:00Z"));

  private static final AuditEntry CHANGED =
      new AuditEntry(
          LARKFIELD,
          2,
          UUID.fromString("0197a000-0000-7000-8000-000000000002"),
          "admin.larkfield",
          "USER",
          "tenant-admin",
          "user.change",
          "user",
          "nadia.agent",
          "Left \"today\"\n\\ line two\u0001\t<é/>",
          "::1",
          null,
          Map.of("enabled", true),
          Map.of("enabled", false),
          Instant.parse("2026-12-24T09:15:01.250Z"));

  private static final AuditEntry REPRICED =
      new AuditEntry(
          LARKFIELD,
          3,
          UUID.fromString("0197a000-0000-7000-8000-000000000003"),
          "billing",
          "SERVICE",
          null,
          "price.change",
          "price",
          "0197a000-0000-7000-8000-0000000000ff",
          null,
          null,
          null,
          Map.of("amount", new BigDecimal("99.900")),
          fields(
              "steps",
              List.of(
                  fields("price", new BigDecimal("0.0500"), "from", 0),
                  fields("price", new BigDecimal("-3.5"), "from", 10L)),
              "amount",
              new BigDecimal("1.2E+3")),
          Instant.parse("2026-12-24T09:15:01.250001999Z"));

  @Test
  void threeFixedRowsGiveTheValuesOfSha256sum() {
    byte[] first =
        follows(
            AuditChain.start(),
            CREATED,
            """
            {"action":"user.create","actorId":"admin.larkfield","actorKind":"USER","after":{"enabled":true,"firstName":"Zoë","roles":["agent","auditor"]},"at":"2026-12-24T09:15:00.000000Z","before":null,"id":"0197a000-0000-7000-8000-000000000001","reason":null,"role":"tenant-admin","seq":1,"sourceIp":"10.0.0.7","subjectId":"nadia.agent","subjectType":"user","tenantId":"0197a000-0000-7000-8000-00000000000a","traceId":"4bf92f3577b34da6a3ce929d0e0e4736"}""",
            "757496e218405146530f8dc20fc0098dcb89ec97a785938fe2af79c2af824acc");
    byte[] second =
        follows(
            first,
            CHANGED,
            """
            {"action":"user.change","actorId":"admin.larkfield","actorKind":"USER","after":{"enabled":false},"at":"2026-12-24T09:15:01.250000Z","before":{"enabled":true},"id":"0197a000-0000-7000-8000-000000000002","reason":"Left \\"today\\"\\n\\\\ line two\\u0001\\t<é/>","role":"tenant-admin","seq":2,"sourceIp":"::1","subjectId":"nadia.agent","subjectType":"user","tenantId":"0197a000-0000-7000-8000-00000000000a","traceId":null}""",
            "a8a245181aba2d341723f6487cf66aa064be995d1485d594d4f71b98edfa3b99");
    follows(
        second,
        REPRICED,
        """
        {"action":"price.change","actorId":"billing","actorKind":"SERVICE","after":{"amount":1200,"steps":[{"from":0,"price":0.05},{"from":10,"price":-3.5}]},"at":"2026-12-24T09:15:01.250001Z","before":{"amount":99.9},"id":"0197a000-0000-7000-8000-000000000003","reason":null,"role":null,"seq":3,"sourceIp":null,"subjectId":"0197a000-0000-7000-8000-0000000000ff","subjectType":"price","tenantId":"0197a000-0000-7000-8000-00000000000a","traceId":null}""",
        "c2afa84eb28898c19eb4267d14784e28ee49b41e99a2e5bb036fc426069d73ae");
  }

  @Test
  void theFirstRowFollowsThirtyTwoZeroBytes() {
    AuditChain.start()[0] = 1;
    assertThat(AuditChain.start()).as("the caller gets a copy").isEqualTo(new byte[32]);
  }

  @Test
  void valuesWithoutOneSpellingAreRefused() {
    assertThatThrownBy(() -> CanonicalJson.of(Instant.EPOCH))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CanonicalJson.of(new BigDecimal("1E+999999999")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CanonicalJson.of(Double.NaN))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static byte[] follows(byte[] previous, AuditEntry entry, String text, String expected) {
    assertThat(CanonicalJson.of(entry.fields())).isEqualTo(text);
    byte[] hash = AuditChain.next(previous, entry);
    assertThat(HexFormat.of().formatHex(hash)).isEqualTo(expected);
    return hash;
  }

  private static Map<String, Object> fields(Object... namesAndValues) {
    Map<String, Object> fields = new LinkedHashMap<>();
    for (int i = 0; i < namesAndValues.length; i += 2) {
      fields.put((String) namesAndValues[i], namesAndValues[i + 1]);
    }
    assertThat(fields).hasSize(Arrays.asList(namesAndValues).size() / 2);
    return fields;
  }
}
