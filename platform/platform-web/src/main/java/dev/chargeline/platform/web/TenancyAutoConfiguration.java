package dev.chargeline.platform.web;

import dev.chargeline.platform.core.SignedLinks;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;

@AutoConfiguration(
    afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
    beforeName = {
      "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
      "org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration"
    })
@Import({BrokenAnswers.class, ErrorPage.class, Problems.class, TestClock.class})
class TenancyAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  TenantTransactionManager transactionManager(DataSource dataSource) {
    return new TenantTransactionManager(dataSource);
  }

  @Bean
  TenantDirectory tenantDirectory(JdbcClient database) {
    return new TenantDirectory(database);
  }

  @Bean
  Rounds rounds(TenantDirectory tenantDirectory) {
    return new Rounds(tenantDirectory);
  }

  @Bean
  Permissions permissions(MeterRegistry metrics) {
    return new Permissions(metrics);
  }

  @Bean
  Cursors cursors(@Value("${chargeline.cursor-key}") String key) {
    return new Cursors(key);
  }

  @Bean
  WebMvcRegistrations tenantScope(
      JdbcClient database,
      TenantTransactionManager transactions,
      TenantDirectory tenants,
      ObjectProvider<SignedLinks> links,
      ObjectProvider<NetworkCallers> network,
      Clock clock,
      Permissions permissions,
      @Value("${chargeline.cursor-key}") String key) {
    return new WebMvcRegistrations() {
      @Override
      public RequestMappingHandlerAdapter getRequestMappingHandlerAdapter() {
        return new TenantScopedHandlerAdapter(
            tenants,
            links,
            network,
            clock,
            permissions,
            new IdempotentCalls(database, transactions, clock, key));
      }
    };
  }
}
