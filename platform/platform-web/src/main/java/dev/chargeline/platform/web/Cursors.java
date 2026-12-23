package dev.chargeline.platform.web;

import dev.chargeline.platform.core.Signatures;
import dev.chargeline.platform.core.TenantContext;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.json.JsonMapper;

public final class Cursors {

  private static final int USUAL = 25;
  private static final int MOST = 100;
  private static final JsonMapper JSON = JsonMapper.shared();

  private final Signatures signatures;

  Cursors(String key) {
    this.signatures = new Signatures(key.getBytes(StandardCharsets.UTF_8));
  }

  public static int size(Integer limit) {
    if (limit == null) {
      return USUAL;
    }
    if (limit < 1 || limit > MOST) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "limit-invalid", "A page has 1 to 100 entries.");
    }
    return limit;
  }

  public String after(String list, String... position) {
    return signatures.sign(place(list), JSON.writeValueAsBytes(position));
  }

  public List<String> read(String list, String cursor, int parts) {
    if (cursor == null) {
      return List.of();
    }
    List<String> position =
        signatures
            .read(place(list), cursor)
            .map(content -> List.of(JSON.readValue(content, String[].class)))
            .orElseThrow(Cursors::invalid);
    if (position.size() != parts) {
      throw invalid();
    }
    return position;
  }

  private static String place(String list) {
    return TenantContext.current().map(Object::toString).orElse("platform") + " " + list;
  }

  private static ErrorResponseException invalid() {
    return Problems.refusal(
        HttpStatus.BAD_REQUEST,
        "cursor-invalid",
        "This page mark does not belong to this list. Start again from the first page.");
  }
}
