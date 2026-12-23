package dev.chargeline.platform.test;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;

public final class RoundTrips implements BeanPostProcessor, ClientHttpRequestInterceptor {

  private static final String TENANT_SETTING = "set_config('app.tenant_id'";

  private final List<String> seen = new CopyOnWriteArrayList<>();
  private volatile Thread measured;

  public interface Work<E extends Exception> {
    void run() throws E;
  }

  public <E extends Exception> int during(Work<E> work) throws E {
    seen.clear();
    measured = Thread.currentThread();
    work.run();
    return seen.size();
  }

  public List<String> seen() {
    return List.copyOf(seen);
  }

  public DataSource watching(DataSource source) {
    return (DataSource) watching(source, DataSource.class, "");
  }

  @Override
  public Object postProcessAfterInitialization(Object bean, String name) {
    return switch (bean) {
      case DataSource source -> watching(source);
      case RestClient.Builder client -> client.requestInterceptor(this);
      default -> bean;
    };
  }

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    count(request.getMethod() + " " + request.getURI());
    return execution.execute(request, body);
  }

  private void count(String trip) {
    if (Thread.currentThread() == measured || RequestContextHolder.getRequestAttributes() != null) {
      seen.add(trip);
    }
  }

  private Object watching(Object target, Class<?> type, String sql) {
    InvocationHandler handler =
        (proxy, method, arguments) -> {
          String text =
              arguments != null && arguments.length > 0 && arguments[0] instanceof String first
                  ? first
                  : sql;
          if (target instanceof Statement
              && method.getName().startsWith("execute")
              && !text.contains(TENANT_SETTING)) {
            count(text);
          }
          Object result = answer(target, method, arguments);
          Class<?> kind = method.getReturnType();
          return Connection.class.isAssignableFrom(kind) || Statement.class.isAssignableFrom(kind)
              ? watching(result, kind, text)
              : result;
        };
    return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler);
  }

  private static Object answer(Object target, Method method, Object[] arguments) throws Throwable {
    try {
      return method.invoke(target, arguments);
    } catch (InvocationTargetException failed) {
      throw failed.getCause();
    }
  }
}
