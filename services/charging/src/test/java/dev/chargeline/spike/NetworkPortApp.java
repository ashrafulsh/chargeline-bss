package dev.chargeline.spike;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.AbstractProtocol;
import org.apache.coyote.http2.Http2Protocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.apache.tomcat.util.threads.VirtualThreadExecutor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

@SpringBootConfiguration
@EnableAutoConfiguration(
    excludeName = {
      "dev.chargeline.platform.messaging.MessagingAutoConfiguration",
      "dev.chargeline.platform.web.TenancyAutoConfiguration",
      "dev.chargeline.platform.web.IdentityAutoConfiguration",
      "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration",
      "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
      "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
      "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
      "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
      "org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration"
    })
class NetworkPortApp {

  private static final String NETWORK_PATHS = "/spike/";

  @Bean
  RouterFunction<ServerResponse> ping() {
    return RouterFunctions.route()
        .GET(NETWORK_PATHS + "ping", request -> ServerResponse.ok().build())
        .build();
  }

  @Bean
  WebServerFactoryCustomizer<TomcatServletWebServerFactory> networkPort(
      @Value("${network.port}") int port,
      @Value("${network.key-store}") String keyStore,
      @Value("${network.trust-store}") String trustStore,
      @Value("${network.password}") String password) {
    return factory ->
        factory.addAdditionalConnectors(connector(port, keyStore, trustStore, password));
  }

  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE)
  OncePerRequestFilter eachPortHasItsPaths(@Value("${network.port}") int port) {
    return new OncePerRequestFilter() {
      @Override
      protected void doFilterInternal(
          HttpServletRequest request, HttpServletResponse response, FilterChain chain)
          throws ServletException, IOException {
        boolean networkPort = request.getLocalPort() == port;
        boolean networkPath = request.getServletPath().startsWith(NETWORK_PATHS);
        if (networkPort == networkPath) {
          chain.doFilter(request, response);
        } else {
          response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
      }
    };
  }

  private static Connector connector(
      int port, String keyStore, String trustStore, String password) {
    SSLHostConfig tls = new SSLHostConfig();
    tls.setProtocols("TLSv1.2+TLSv1.3");
    tls.setCertificateVerification("required");
    tls.setTruststoreFile(trustStore);
    tls.setTruststorePassword(password);
    SSLHostConfigCertificate certificate =
        new SSLHostConfigCertificate(tls, SSLHostConfigCertificate.Type.UNDEFINED);
    certificate.setCertificateKeystoreFile(keyStore);
    certificate.setCertificateKeystorePassword(password);
    certificate.setCertificateKeyAlias("server");
    tls.addCertificate(certificate);

    Connector connector = new Connector();
    connector.setPort(port);
    connector.setScheme("https");
    connector.setSecure(true);
    connector.setProperty("address", "127.0.0.1");
    connector.setProperty("SSLEnabled", "true");
    connector.addSslHostConfig(tls);
    connector.addUpgradeProtocol(new Http2Protocol());
    ((AbstractProtocol<?>) connector.getProtocolHandler())
        .setExecutor(new VirtualThreadExecutor("network-"));
    return connector;
  }
}
