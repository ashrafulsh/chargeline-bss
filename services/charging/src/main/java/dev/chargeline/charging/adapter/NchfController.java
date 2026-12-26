package dev.chargeline.charging.adapter;

import dev.chargeline.charging.adapter.NchfMessages.Answer;
import dev.chargeline.charging.adapter.NchfRefused.Cause;
import dev.chargeline.charging.application.NetworkClients;
import dev.chargeline.charging.application.Sessions;
import dev.chargeline.charging.domain.UsageReport;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.charging.domain.Verdict;
import dev.chargeline.platform.core.TenantSource;
import io.micrometer.common.KeyValue;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.ServerHttpObservationFilter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@ConditionalOnBooleanProperty("chargeline.nchf.enabled")
@TenantSource(TenantSource.Kind.NF)
@RequestMapping(
    path = NetworkPort.PATHS + "v3/chargingdata",
    consumes = MediaType.APPLICATION_JSON_VALUE)
class NchfController {

  private static final String CLIENT = "dev.chargeline.charging.application.NetworkClients$Client";
  private static final String SESSIONS = "v3/chargingdata/";
  private static final int MOST_BYTES = 64 * 1024;

  private final JsonMapper json;
  private final Sessions sessions;

  NchfController(JsonMapper json, Sessions sessions) {
    this.json = json;
    this.sessions = sessions;
  }

  @PostMapping
  ResponseEntity<Answer> create(
      @RequestAttribute(CLIENT) NetworkClients.Client client,
      HttpServletRequest request,
      InputStream body)
      throws IOException {
    NchfMessages.Report report = read(client, body);
    Verdict verdict = taken(request, report.read(report.opening(), null, client));
    return ResponseEntity.created(URI.create(NetworkPort.PATHS + SESSIONS + verdict.session()))
        .body(Answer.of(verdict));
  }

  @PostMapping("/{session}/update")
  ResponseEntity<Answer> update(
      @RequestAttribute(CLIENT) NetworkClients.Client client,
      @PathVariable String session,
      HttpServletRequest request,
      InputStream body)
      throws IOException {
    Verdict verdict = taken(request, read(client, body).read(Kind.UPDATE, id(session), client));
    return ResponseEntity.ok(Answer.of(verdict));
  }

  @PostMapping("/{session}/release")
  ResponseEntity<Void> release(
      @RequestAttribute(CLIENT) NetworkClients.Client client,
      @PathVariable String session,
      HttpServletRequest request,
      InputStream body)
      throws IOException {
    taken(request, read(client, body).read(Kind.RELEASE, id(session), client));
    return ResponseEntity.noContent().build();
  }

  private Verdict taken(HttpServletRequest request, UsageReport report) {
    Verdict verdict = sessions.take(report);
    ServerHttpObservationFilter.findObservationContext(request)
        .ifPresent(
            seen -> {
              UUID session = verdict.session() == null ? report.session() : verdict.session();
              if (session != null) {
                seen.addHighCardinalityKeyValue(
                    KeyValue.of("charging.session", session.toString()));
              }
              seen.addHighCardinalityKeyValue(
                  KeyValue.of(
                      "charging.groups",
                      report.groups().stream()
                          .map(group -> String.valueOf(group.code()))
                          .collect(Collectors.joining(","))));
            });
    refuse(verdict);
    return verdict;
  }

  private static UUID id(String text) {
    try {
      UUID id = UUID.fromString(text);
      if (id.toString().equalsIgnoreCase(text)) {
        return id;
      }
    } catch (IllegalArgumentException notAnId) {
      throw new NchfRefused(Cause.RESOURCE_URI_STRUCTURE_NOT_FOUND);
    }
    throw new NchfRefused(Cause.RESOURCE_URI_STRUCTURE_NOT_FOUND);
  }

  private static void refuse(Verdict verdict) {
    Cause cause =
        switch (verdict.result()) {
          case OPENED, UPDATED, RELEASED -> null;
          case INCOMPLETE -> Cause.CHARGING_FAILED;
          case REJECTED -> Cause.END_USER_REQUEST_REJECTED;
          case NO_QUOTA -> Cause.QUOTA_LIMIT_REACHED;
          case LINE_UNKNOWN -> Cause.USER_UNKNOWN;
          case SESSION_UNKNOWN -> Cause.RESOURCE_URI_STRUCTURE_NOT_FOUND;
        };
    if (cause != null) {
      throw new NchfRefused(cause);
    }
  }

  private NchfMessages.Report read(NetworkClients.Client client, InputStream body)
      throws IOException {
    byte[] content = body.readNBytes(MOST_BYTES + 1);
    if (content.length > MOST_BYTES) {
      throw new NchfRefused(Cause.TOO_LARGE);
    }
    NchfMessages.Report report;
    try {
      report = json.readValue(content, NchfMessages.Report.class);
    } catch (JacksonException broken) {
      throw new NchfRefused(Cause.CHARGING_FAILED);
    }
    if (report == null) {
      throw new NchfRefused(Cause.CHARGING_FAILED);
    }
    if (report.tenantIdentifier() != null
        && !report.tenantIdentifier().equals(client.operatorName())) {
      throw NetworkPort.notRegistered();
    }
    return report;
  }
}
