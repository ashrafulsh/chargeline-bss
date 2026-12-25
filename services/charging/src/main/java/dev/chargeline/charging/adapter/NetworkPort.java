package dev.chargeline.charging.adapter;

import dev.chargeline.charging.application.NetworkClients;
import dev.chargeline.platform.web.NetworkCallers;
import dev.chargeline.platform.web.Problems;
import dev.chargeline.platform.web.TokenGate;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.time.Duration;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.Http11NioProtocol;
import org.apache.coyote.http2.Http2Protocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.apache.tomcat.util.threads.VirtualThreadExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("chargeline.nchf.enabled")
@EnableConfigurationProperties(NetworkPort.Settings.class)
class NetworkPort {

  @ConfigurationProperties("chargeline.nchf")
  record Settings(String address, int port, Path keyStore, Path trustStore, String storePassword) {}

  static final String PATHS = "/nchf-convergedcharging/";

  private static final String AUDIENCE = "chargeline-nchf";
  private static final String SCOPE = "SCOPE_nchf-convergedcharging";
  private static final String CERTIFICATES = "jakarta.servlet.request.X509Certificate";
  private static final int HEADER_BYTES = 16 * 1024;
  private static final Duration IDLE = Duration.ofMinutes(5);
  private static final Duration SLOW = Duration.ofSeconds(5);

  @Bean
  WebServerFactoryCustomizer<TomcatServletWebServerFactory> networkConnector(Settings settings) {
    return factory -> factory.addAdditionalConnectors(connector(settings));
  }

  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE)
  OncePerRequestFilter eachPortHasItsPaths(Settings settings) {
    return new OncePerRequestFilter() {
      @Override
      protected void doFilterInternal(
          HttpServletRequest request, HttpServletResponse response, FilterChain chain)
          throws ServletException, IOException {
        boolean networkPath = request.getServletPath().startsWith(PATHS);
        if (networkPath == (request.getLocalPort() == settings.port())) {
          chain.doFilter(request, response);
        } else {
          response.setStatus(HttpServletResponse.SC_NOT_FOUND);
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

  static Connector connector(Settings settings) {
    Connector connector = new Connector();
    connector.setPort(settings.port());
    connector.setScheme("https");
    connector.setSecure(true);
    connector.setAllowTrace(false);
    connector.setXpoweredBy(false);
    connector.setProperty("address", settings.address());
    connector.setProperty("SSLEnabled", "true");
    connector.addSslHostConfig(tls(settings));

    Http11NioProtocol protocol = (Http11NioProtocol) connector.getProtocolHandler();
    protocol.setExecutor(new VirtualThreadExecutor("network-"));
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

  private static SSLHostConfig tls(Settings settings) {
    SSLHostConfig tls = new SSLHostConfig();
    tls.setProtocols("TLSv1.2+TLSv1.3");
    tls.setCertificateVerification("required");
    tls.setTruststoreFile(settings.trustStore().toString());
    tls.setTruststorePassword(settings.storePassword());
    SSLHostConfigCertificate certificate =
        new SSLHostConfigCertificate(tls, SSLHostConfigCertificate.Type.UNDEFINED);
    certificate.setCertificateKeystoreFile(settings.keyStore().toString());
    certificate.setCertificateKeystorePassword(settings.storePassword());
    certificate.setCertificateKeyAlias("server");
    tls.addCertificate(certificate);
    return tls;
  }

  private static int millis(Duration duration) {
    return Math.toIntExact(duration.toMillis());
  }
}
