package dev.chargeline.gateway.adapter;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.stereotype.Component;

@Component
class UsageUpload implements ClientHttpRequestFactory {

  static final long LONGEST_BODY = 65L * 1024 * 1024;

  private static final String PATH = "/api/mediation/v1/files";

  private final ClientHttpRequestFactory uploads;
  private final ClientHttpRequestFactory others;

  UsageUpload(
      ClientHttpRequestFactoryBuilder<?> clients,
      HttpClientSettings settings,
      @Value("${chargeline.gateway.upload-timeout}") Duration patience) {
    this.uploads = clients.build(settings.withReadTimeout(patience));
    this.others = clients.build(settings);
  }

  static boolean is(String method, String path) {
    return HttpMethod.POST.matches(method) && PATH.equals(path);
  }

  @Override
  public ClientHttpRequest createRequest(URI address, HttpMethod method) throws IOException {
    return (is(method.name(), address.getRawPath()) ? uploads : others)
        .createRequest(address, method);
  }
}
