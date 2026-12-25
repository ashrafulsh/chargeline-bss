package dev.chargeline.charging.adapter;

import dev.chargeline.charging.adapter.NchfRefused.Cause;
import dev.chargeline.charging.application.NetworkClients;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@ConditionalOnBooleanProperty("chargeline.nchf.enabled")
@TenantSource(Kind.NF)
@RequestMapping(
    path = NetworkPort.PATHS + "v3/chargingdata",
    consumes = MediaType.APPLICATION_JSON_VALUE)
class NchfController {

  private static final String CLIENT = "dev.chargeline.charging.application.NetworkClients$Client";
  private static final int MOST_BYTES = 64 * 1024;

  private final JsonMapper json;

  NchfController(JsonMapper json) {
    this.json = json;
  }

  @PostMapping
  ResponseEntity<NchfMessages.Answer> create(
      @RequestAttribute(CLIENT) NetworkClients.Client client, InputStream body) throws IOException {
    read(client, body);
    throw new NchfRefused(Cause.USER_UNKNOWN);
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
