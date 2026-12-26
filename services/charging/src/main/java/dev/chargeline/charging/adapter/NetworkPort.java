package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.NetworkClients;
import dev.chargeline.platform.web.NetworkCallers;
import dev.chargeline.platform.web.Problems;
import dev.chargeline.platform.web.TenantKeys;
import dev.chargeline.platform.web.TokenGate;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.Http11NioProtocol;
import org.apache.coyote.http2.Http2Protocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.apache.tomcat.util.threads.VirtualThreadExecutor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("chargeline.nchf.enabled")
@EnableConfigurationProperties(NetworkPort.Settings.class)
class NetworkPort {

  @ConfigurationProperties("chargeline.nchf")
  record Settings(
      String address, int port, String bundle, int connections, int atOnce, Duration patience) {}

  static final String PATHS = "/nchf-convergedcharging/";

  private static final String AUDIENCE = "chargeline-nchf";
  private static final String SCOPE = "SCOPE_nchf-convergedcharging";
  private static final String CERTIFICATES = "jakarta.servlet.request.X509Certificate";
  private static final int HEADER_BYTES = 16 * 1024;
  private static final Duration IDLE = Duration.ofMinutes(5);
  private static final Duration SLOW = Duration.ofSeconds(5);
  private static final Duration[] STEPS =
      LongStream.of(10, 25, 50, 75, 100, 200, 400, 1_000, 5_000)
          .mapToObj(Duration::ofMillis)
          .toArray(Duration[]::new);

  @Bean
  WebServerFactoryCustomizer<TomcatServletWebServerFactory> networkConnector(
      Settings settings, SslBundles bundles) {
    return factory ->
        factory.addAdditionalConnectors(connector(settings, bundles.getBundle(settings.bundle())));
  }

  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE)
  OncePerRequestFilter eachPortHasItsPaths(
      Settings settings, JsonMapper json, MeterRegistry metrics) {
    Semaphore turns = new Semaphore(settings.atOnce());
    return new OncePerRequestFilter() {
      @Override
      protected void doFilterInternal(
          HttpServletRequest request, HttpServletResponse response, FilterChain chain)
          throws ServletException, IOException {
        boolean networkPath = request.getServletPath().startsWith(PATHS);
        if (networkPath != (request.getLocalPort() == settings.port())) {
          response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        } else if (networkPath) {
          measured(request, response, chain);
        } else {
          chain.doFilter(request, response);
        }
      }

      private void measured(
          HttpServletRequest request, HttpServletResponse response, FilterChain chain)
          throws ServletException, IOException {
        long start = System.nanoTime();
        int result = HttpStatus.INTERNAL_SERVER_ERROR.value();
        try {
          inTurn(request, response, chain);
          result = response.getStatus();
        } finally {
          Timer.builder("cl.nchf")
              .tags("operation", operationOf(request), "result", String.valueOf(result))
              .serviceLevelObjectives(STEPS)
              .register(metrics)
              .record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        }
      }

      private void inTurn(
          HttpServletRequest request, HttpServletResponse response, FilterChain chain)
          throws ServletException, IOException {
        if (!hasTurn()) {
          response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
          response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
          json.writeValue(response.getOutputStream(), NchfProblems.congested());
          return;
        }
        try {
          chain.doFilter(request, response);
        } finally {
          turns.release();
        }
      }

      private boolean hasTurn() {
        try {
          return turns.tryAcquire(settings.patience().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException stopped) {
          Thread.currentThread().interrupt();
          return false;
        }
      }
    };
  }

  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE)
  SecurityFilterChain networkFunctionsOnly(HttpSecurity http, TokenGate gate, Settings settings) {
    return gate.closeBehind(
            http.securityMatcher(request -> request.getLocalPort() == settings.port())
                .authorizeHttpRequests(
                    paths ->
                        paths
                            .dispatcherTypeMatchers(DispatcherType.ERROR)
                            .permitAll()
                            .anyRequest()
                            .hasAuthority(SCOPE)),
            gate.decoderFor(AUDIENCE))
        .build();
  }

  @Bean
  NetworkCallers networkCallers(NetworkClients clients) {
    return (request, token) -> {
      NetworkClients.Client client =
          clients
              .find(token.getClaimAsString("azp"))
              .filter(known -> known.isShownBy(subjectOf(request)))
              .orElseThrow(NetworkPort::notRegistered);
      request.setAttribute(NetworkClients.Client.class.getName(), client);
      return client.operator();
    };
  }

  @Bean
  TenantKeys chargingKeys(
      JdbcClient database, Clock clock, @Value("${charging_master_key:}") String masterKey) {
    return new TenantKeys(database, clock, "charging_master_key", masterKey);
  }

  private static String operationOf(HttpServletRequest request) {
    String path = request.getServletPath();
    if (path.endsWith("/chargingdata")) {
      return "create";
    }
    return path.endsWith("/update") ? "update" : path.endsWith("/release") ? "release" : "other";
  }

  static ErrorResponseException notRegistered() {
    return Problems.refusal(
        HttpStatus.FORBIDDEN,
        "network-client.unknown",
        "This client is not registered with this certificate and operator.");
  }

  private static String subjectOf(HttpServletRequest request) {
    X509Certificate[] shown = (X509Certificate[]) request.getAttribute(CERTIFICATES);
    return shown == null ? null : shown[0].getSubjectX500Principal().getName();
  }

  private static Connector connector(Settings settings, SslBundle bundle) {
    Connector connector = new Connector();
    connector.setPort(settings.port());
    connector.setScheme("https");
    connector.setSecure(true);
    connector.setAllowTrace(false);
    connector.setXpoweredBy(false);
    connector.setProperty("address", settings.address());
    connector.setProperty("SSLEnabled", "true");
    connector.addSslHostConfig(tls(bundle));

    Http11NioProtocol protocol = (Http11NioProtocol) connector.getProtocolHandler();
    protocol.setExecutor(new VirtualThreadExecutor("network-"));
    protocol.setMaxConnections(settings.connections());
    protocol.setConnectionTimeout(millis(SLOW));
    protocol.setKeepAliveTimeout(millis(IDLE));
    protocol.setMaxHttpHeaderSize(HEADER_BYTES);

    Http2Protocol streams = new Http2Protocol();
    streams.setReadTimeout(SLOW.toMillis());
    streams.setWriteTimeout(SLOW.toMillis());
    streams.setStreamReadTimeout(SLOW.toMillis());
    streams.setStreamWriteTimeout(SLOW.toMillis());
    streams.setKeepAliveTimeout(IDLE.toMillis());
    connector.addUpgradeProtocol(streams);
    return connector;
  }

  private static SSLHostConfig tls(SslBundle bundle) {
    SSLHostConfig tls = new SSLHostConfig();
    tls.setProtocols("TLSv1.2+TLSv1.3");
    tls.setCertificateVerification("required");
    tls.setTrustStore(
        Objects.requireNonNull(
            bundle.getStores().getTrustStore(), "the network port needs an authority"));
    SSLHostConfigCertificate certificate =
        new SSLHostConfigCertificate(tls, SSLHostConfigCertificate.Type.UNDEFINED);
    certificate.setCertificateKeystore(bundle.getStores().getKeyStore());
    certificate.setCertificateKeystorePassword(
        Objects.requireNonNullElse(bundle.getStores().getKeyStorePassword(), ""));
    certificate.setCertificateKeyAlias(bundle.getKey().getAlias());
    tls.addCertificate(certificate);
    return tls;
  }

  private static int millis(Duration duration) {
    return Math.toIntExact(duration.toMillis());
  }
}
