package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.NotifyCalls;
import dev.chargeline.charging.domain.Notice;
import dev.chargeline.charging.domain.NotifyAddress;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnBooleanProperty("chargeline.nchf.enabled")
class NotifyClient implements NotifyCalls {

  private static final Timeout TO_CONNECT = Timeout.ofSeconds(2);
  private static final Timeout TO_ANSWER = Timeout.ofSeconds(5);
  private static final Timeout CONNECTION_KEPT = Timeout.ofMinutes(1);
  private static final int LONGEST_CALL_SECONDS = 10;
  private static final int MOST = 32;

  private static final class Forbidden extends UnknownHostException {
    private Forbidden(String host) {
      super(host + " has an address that no network function may have");
    }
  }

  private record CheckedNames(DnsResolver names, Set<String> allowed) implements DnsResolver {

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
      return checked(host, false);
    }

    @Override
    public List<InetSocketAddress> resolve(String host, int port) throws UnknownHostException {
      return List.of(checked(host, allowed.contains(host + ":" + port))).stream()
          .map(address -> new InetSocketAddress(address, port))
          .toList();
    }

    private InetAddress[] checked(String host, boolean mayBeInside) throws UnknownHostException {
      InetAddress[] found = names.resolve(host);
      for (InetAddress address : found) {
        if (NotifyAddress.isNeverAllowed(address)
            || !mayBeInside && !NotifyAddress.isPublic(address)) {
          throw new Forbidden(host);
        }
      }
      return found;
    }

    @Override
    public String resolveCanonicalHostname(String host) {
      return host;
    }
  }

  private final CloseableHttpClient http;

  @Autowired
  NotifyClient(
      SslBundles bundles,
      @Value("${chargeline.nchf.bundle}") String bundle,
      @Value("${chargeline.notify.allowed}") Set<String> allowed) {
    this(bundles.getBundle(bundle).createSslContext(), allowed, SystemDefaultDnsResolver.INSTANCE);
  }

  NotifyClient(SSLContext tls, Set<String> allowed, DnsResolver names) {
    this.http =
        HttpClients.custom()
            .setConnectionManager(
                PoolingHttpClientConnectionManagerBuilder.create()
                    .setDnsResolver(new CheckedNames(names, allowed))
                    .setTlsSocketStrategy(new DefaultClientTlsStrategy(tls))
                    .setMaxConnPerRoute(MOST)
                    .setMaxConnTotal(MOST)
                    .setDefaultConnectionConfig(
                        ConnectionConfig.custom()
                            .setConnectTimeout(TO_CONNECT)
                            .setSocketTimeout(TO_ANSWER)
                            .setTimeToLive(CONNECTION_KEPT)
                            .build())
                    .build())
            .setDefaultRequestConfig(
                RequestConfig.custom()
                    .setResponseTimeout(TO_ANSWER)
                    .setConnectionRequestTimeout(TO_CONNECT)
                    .setProtocolUpgradeEnabled(false)
                    .build())
            .disableRedirectHandling()
            .disableAutomaticRetries()
            .disableCookieManagement()
            .disableAuthCaching()
            .disableContentCompression()
            .build();
  }

  @Override
  public int tell(URI address, Notice.Kind kind) {
    HttpPost call = new HttpPost(address);
    call.setEntity(
        new StringEntity(
            "{\"notificationType\":\"" + kind.name() + "\"}", ContentType.APPLICATION_JSON));
    CompletableFuture<Void> end =
        CompletableFuture.runAsync(
            call::cancel,
            CompletableFuture.delayedExecutor(LONGEST_CALL_SECONDS, TimeUnit.SECONDS));
    try (ClassicHttpResponse answer = http.executeOpen(HttpHost.create(address), call, null)) {
      if (answer.getCode() / 100 == 3) {
        throw new Refused("it points to another address");
      }
      return answer.getCode();
    } catch (Forbidden forbidden) {
      throw new Refused(forbidden.getMessage());
    } catch (IOException failed) {
      throw new Unheard(failed.getClass().getSimpleName());
    } finally {
      end.cancel(false);
    }
  }

  @PreDestroy
  void close() throws IOException {
    http.close();
  }
}
