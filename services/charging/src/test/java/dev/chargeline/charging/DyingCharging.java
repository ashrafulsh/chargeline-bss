package dev.chargeline.charging;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.support.GenericApplicationContext;

final class DyingCharging {

  enum Point {
    BEFORE_THE_LOCK,
    AFTER_THE_LOCK,
    BEFORE_THE_WRITE,
    DURING_THE_WRITE,
    BEFORE_THE_COMMIT,
    AFTER_THE_COMMIT
  }

  static final String POINT = "DIES_AT";
  static final String NOW = "IT_IS";
  static final int DIED = 77;

  private static final Point DEATH = Point.valueOf(System.getenv(POINT));
  private static final AtomicBoolean WORKING = new AtomicBoolean();
  private static final ThreadLocal<Boolean> WROTE = ThreadLocal.withInitial(() -> false);

  private DyingCharging() {}

  public static void main(String[] arguments) {
    Clock clock = Clock.fixed(Instant.parse(System.getenv(NOW)), ZoneOffset.UTC);
    new SpringApplicationBuilder(ChargingApplication.class)
        .initializers(
            (GenericApplicationContext context) -> {
              context.registerBean(
                  "clockOfTheTest", Clock.class, () -> clock, bean -> bean.setPrimary(true));
              context.registerBean("death", Death.class, Death::new);
            })
        .run(arguments);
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
          boolean isCommit = method.getName().equals("commit") && WROTE.get();
          if (isRun) {
            before(text);
          }
          if (isCommit) {
            dieAt(Point.BEFORE_THE_COMMIT);
          }
          Object result = answer(target, method, arguments);
          if (isRun) {
            after(text);
          }
          if (isCommit) {
            dieAt(Point.AFTER_THE_COMMIT);
          }
          Class<?> kind = method.getReturnType();
          return Connection.class.isAssignableFrom(kind) || Statement.class.isAssignableFrom(kind)
              ? dying(result, kind, text)
              : result;
        });
  }

  private static void before(String sql) {
    if (sql.contains("session_scene")) {
      WORKING.set(true);
      dieAt(Point.BEFORE_THE_LOCK);
    }
    if (sql.contains("session_write")) {
      dieAt(Point.BEFORE_THE_WRITE);
      if (DEATH == Point.DURING_THE_WRITE) {
        Thread.ofPlatform()
            .start(
                () -> {
                  LockSupport.parkNanos(1_000_000);
                  dieAt(Point.DURING_THE_WRITE);
                });
      }
    }
  }

  private static void after(String sql) {
    if (sql.contains("session_scene")) {
      dieAt(Point.AFTER_THE_LOCK);
    }
    if (sql.contains("session_write")) {
      dieAt(Point.DURING_THE_WRITE);
      WROTE.set(true);
    }
  }

  private static void dieAt(Point point) {
    if (WORKING.get() && DEATH == point) {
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
