package dev.chargeline.mediation;

import dev.chargeline.mediation.application.UsageFiles;
import dev.chargeline.platform.core.TenantContext;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.support.GenericApplicationContext;

final class DyingMediation {

  static final String CHUNK = "DIES_IN_CHUNK";
  static final String AFTER_THE_COMMIT = "DIES_AFTER_THE_COMMIT";
  static final String OPERATOR = "OPERATOR_OF_THE_FILE";
  static final String FILE = "FILE_TO_READ";
  static final String NOW = "IT_IS";
  static final int DIED = 77;

  private static final int LAST_CHUNK = Integer.parseInt(System.getenv(CHUNK));
  private static final boolean COMMITS = Boolean.parseBoolean(System.getenv(AFTER_THE_COMMIT));
  private static final AtomicInteger CHUNKS = new AtomicInteger();
  private static final ThreadLocal<Boolean> IS_LAST = ThreadLocal.withInitial(() -> false);

  private DyingMediation() {}

  public static void main(String[] arguments) {
    Clock clock = Clock.fixed(Instant.parse(System.getenv(NOW)), ZoneOffset.UTC);
    var context =
        new SpringApplicationBuilder(MediationApplication.class)
            .initializers(
                (GenericApplicationContext beans) -> {
                  beans.registerBean(
                      "clockOfTheTest", Clock.class, () -> clock, bean -> bean.setPrimary(true));
                  beans.registerBean("death", Death.class, Death::new);
                })
            .run(arguments);
    TenantContext.call(
        UUID.fromString(System.getenv(OPERATOR)),
        () -> {
          context.getBean(UsageFiles.class).work(UUID.fromString(System.getenv(FILE)));
          return null;
        });
    context.close();
  }

  private static final class Death implements BeanPostProcessor {

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
      return bean instanceof DataSource source ? dying(source, DataSource.class, "") : bean;
    }
  }

  private static Object dying(Object target, Class<?> type, String sql) {
    return Proxy.newProxyInstance(
        type.getClassLoader(),
        new Class<?>[] {type},
        (proxy, method, arguments) -> {
          String text =
              arguments != null && arguments.length > 0 && arguments[0] instanceof String first
                  ? first
                  : sql;
          boolean isRun = target instanceof Statement && method.getName().startsWith("execute");
          Object result = answer(target, method, arguments);
          if (isRun && text.contains("add_counts") && CHUNKS.incrementAndGet() == LAST_CHUNK) {
            IS_LAST.set(true);
            dieIf(!COMMITS);
          }
          if (method.getName().equals("commit")) {
            dieIf(IS_LAST.get());
          }
          Class<?> kind = method.getReturnType();
          return Connection.class.isAssignableFrom(kind) || Statement.class.isAssignableFrom(kind)
              ? dying(result, kind, text)
              : result;
        });
  }

  private static void dieIf(boolean isTheEnd) {
    if (isTheEnd) {
      Runtime.getRuntime().halt(DIED);
    }
  }

  private static Object answer(Object target, Method method, Object[] arguments) throws Throwable {
    try {
      return method.invoke(target, arguments);
    } catch (InvocationTargetException failed) {
      throw failed.getCause();
    }
  }
}
