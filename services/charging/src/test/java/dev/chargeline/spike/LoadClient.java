package dev.chargeline.spike;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import org.slf4j.LoggerFactory;

public final class LoadClient {

  private static final long GRANT = 10_485_760;
  private static final int CALLS_PER_SESSION = 10;
  private static final int OPEN_SESSIONS = 1_000;
  private static final int POOL = 24;
  private static final Duration WARM_UP = Duration.ofSeconds(20);

  private final Settings settings;
  private final AccountCharging charging;
  private final List<UUID> accounts;
  private final OutputStream acknowledged;
  private final Queue<Session> idle = new ConcurrentLinkedQueue<>();
  private final AtomicInteger inFlight = new AtomicInteger();
  private final LongAdder answered = new LongAdder();
  private final double roundTrip;
  private final Queue<Long> nanos = new ConcurrentLinkedQueue<>();
  private final Map<String, LongAdder> failures = new ConcurrentHashMap<>();
  private final Map<String, LongAdder> failuresInWarmUp = new ConcurrentHashMap<>();

  private LoadClient(Settings settings, HikariDataSource dataSource)
      throws IOException, SQLException {
    this.settings = settings;
    this.charging = new AccountCharging(dataSource, BalanceSchema.TENANT, Clock.systemUTC());
    this.accounts = new BalanceSchema(dataSource).accounts(settings.accounts());
    this.roundTrip = roundTrip(dataSource);
    this.acknowledged = Files.newOutputStream(settings.folder().resolve("acknowledged.txt"));
  }

  public static void main(String[] arguments) throws Exception {
    ((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).setLevel(Level.WARN);
    Settings settings =
        new Settings(
            Path.of(arguments[0]),
            Integer.parseInt(arguments[1]),
            Integer.parseInt(arguments[2]),
            Integer.parseInt(arguments[3]),
            Duration.parse(arguments[4]));
    try (HikariDataSource dataSource =
        BalanceSchema.pool(
            System.getenv("SPIKE_URL"), System.getenv("SPIKE_PASSWORD"), POOL, 5, 250)) {
      LoadClient client = new LoadClient(settings, dataSource);
      Files.writeString(settings.folder().resolve("ready.txt"), "ready");
      client.run();
    }
  }

  private void run() throws IOException, InterruptedException {
    boolean closedLoop = settings.rate() == 0;
    long start = System.nanoTime();
    long measuredFrom = start + WARM_UP.toNanos();
    long end = measuredFrom + Duration.ofSeconds(settings.seconds()).toNanos();
    int[] waiting = new int[settings.seconds()];
    Semaphore slots = new Semaphore(closedLoop ? POOL : Integer.MAX_VALUE);
    long due = start;
    try (ExecutorService calls = Executors.newVirtualThreadPerTaskExecutor()) {
      for (long number = 1; due < end; number++) {
        long left = due - System.nanoTime();
        while (left > 0) {
          LockSupport.parkNanos(left);
          left = due - System.nanoTime();
        }
        slots.acquire();
        boolean measured = due >= measuredFrom;
        if (measured) {
          waiting[(int) ((due - measuredFrom) / 1_000_000_000L)] = inFlight.get();
        }
        long arrived = due;
        inFlight.incrementAndGet();
        calls.execute(
            () -> {
              callOnce(measured ? failures : failuresInWarmUp);
              inFlight.decrementAndGet();
              slots.release();
              if (measured) {
                nanos.add(System.nanoTime() - arrived);
              }
            });
        due = closedLoop ? System.nanoTime() : start + number * 1_000_000_000L / settings.rate();
      }
    }
    report(waiting, (System.nanoTime() - measuredFrom) / 1e9);
  }

  private void callOnce(Map<String, LongAdder> failures) {
    Session session = idle.size() < OPEN_SESSIONS ? null : idle.poll();
    if (session == null) {
      session = new Session(account());
    }
    Call call = session.next(settings.callerAhead());
    try {
      long granted = charging.handle(call);
      write(call, granted);
      answered.increment();
      session.accept(granted);
    } catch (SQLException | RuntimeException failure) {
      failures.computeIfAbsent(name(failure), key -> new LongAdder()).increment();
    }
    if (!session.finished()) {
      idle.add(session);
    }
  }

  private UUID account() {
    double skewed = Math.pow(ThreadLocalRandom.current().nextDouble(), 3);
    return accounts.get((int) (accounts.size() * skewed));
  }

  private synchronized void write(Call call, long granted) {
    String line =
        String.join(
            " ",
            call.sessionId().toString(),
            Long.toString(call.sequence()),
            call.kind().name(),
            Long.toString(granted));
    try {
      acknowledged.write((line + "\n").getBytes(StandardCharsets.UTF_8));
    } catch (IOException full) {
      throw new IllegalStateException(full);
    }
  }

  private void report(int[] waiting, double measured) throws IOException {
    long[] sorted = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
    Map<String, Object> result = new TreeMap<>();
    result.put("rate", settings.rate());
    result.put("seconds", settings.seconds());
    result.put("measured_seconds", Math.round(measured * 1000) / 1000.0);
    result.put("calls", sorted.length);
    result.put("finished_per_second", Math.round(sorted.length / measured));
    result.put("answered_with_warm_up", answered.sum());
    result.put("round_trip_ms", roundTrip);
    result.put("failures", "\"" + failures + "\"");
    result.put("failures_in_warm_up", "\"" + failuresInWarmUp + "\"");
    for (double percentile : new double[] {50, 90, 95, 99, 99.9, 100}) {
      int index = Math.max(0, (int) Math.ceil(sorted.length * percentile / 100) - 1);
      result.put("p" + percentile + "_ms", Math.round(sorted[index] / 10_000.0) / 100.0);
    }
    result.put("in_flight_each_second", Arrays.toString(waiting));
    StringBuilder json = new StringBuilder("{");
    result.forEach(
        (key, value) ->
            json.append(json.length() > 1 ? ",\n  \"" : "\n  \"")
                .append(key)
                .append("\": ")
                .append(value));
    Files.writeString(settings.folder().resolve("result.json"), json.append("\n}\n"));
  }

  private static double roundTrip(HikariDataSource dataSource) throws SQLException {
    long[] nanos = new long[2_000];
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement("select 1")) {
      for (int turn = 0; turn < nanos.length; turn++) {
        long before = System.nanoTime();
        statement.execute();
        nanos[turn] = System.nanoTime() - before;
      }
    }
    Arrays.sort(nanos);
    return nanos[nanos.length / 2] / 1e6;
  }

  private static String name(Exception failure) {
    return failure instanceof SQLException refused
        ? refused.getClass().getSimpleName() + " " + refused.getSQLState()
        : failure.getClass().getSimpleName();
  }

  private record Settings(Path folder, int rate, int seconds, int accounts, Duration callerAhead) {}

  private static final class Session {
    private final UUID id = UUID.randomUUID();
    private final UUID accountId;
    private long sequence;
    private long granted;
    private Call open;

    private Session(UUID accountId) {
      this.accountId = accountId;
    }

    private Call next(Duration callerAhead) {
      if (open == null) {
        boolean last = sequence == CALLS_PER_SESSION - 1 || sequence > 0 && granted == 0;
        Call.Kind kind =
            sequence == 0 ? Call.Kind.CREATE : last ? Call.Kind.RELEASE : Call.Kind.UPDATE;
        long used = granted == 0 ? 0 : ThreadLocalRandom.current().nextLong(granted + 1);
        open =
            new Call(
                accountId,
                id,
                sequence,
                kind,
                used,
                last ? 0 : GRANT,
                Clock.systemUTC().instant().plus(callerAhead));
      }
      return open;
    }

    private void accept(long units) {
      granted = units;
      sequence++;
      open = open.kind() == Call.Kind.RELEASE ? open : null;
    }

    private boolean finished() {
      return open != null && open.kind() == Call.Kind.RELEASE && sequence > open.sequence();
    }
  }
}
