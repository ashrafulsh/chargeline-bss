package dev.chargeline.charging.application;

import dev.chargeline.charging.application.BalanceView.Entry;
import dev.chargeline.charging.application.BalanceView.Share;
import dev.chargeline.charging.domain.Account;
import dev.chargeline.charging.domain.Bucket;
import dev.chargeline.charging.domain.ChargingRefused;
import dev.chargeline.charging.domain.ChargingRefused.Reason;
import dev.chargeline.charging.domain.Cycle;
import dev.chargeline.charging.domain.Line.Item;
import dev.chargeline.charging.domain.Plan;
import dev.chargeline.platform.core.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BalanceScreen {

  private static final Logger LOG = LoggerFactory.getLogger(BalanceScreen.class);
  private static final Duration KEPT = Duration.ofSeconds(5);
  private static final Duration REST_AFTER_OUTAGE = Duration.ofSeconds(5);

  private final BalanceBook book;
  private final PeriodTable lines;
  private final Plans plans;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final StringRedisTemplate redis;
  private final Clock clock;
  private volatile Instant restingUntil = Instant.MIN;

  BalanceScreen(
      BalanceBook book,
      PeriodTable lines,
      Plans plans,
      JdbcClient database,
      TransactionTemplate transaction,
      StringRedisTemplate redis,
      Clock clock) {
    this.book = book;
    this.lines = lines;
    this.plans = plans;
    this.database = database;
    this.transaction = transaction;
    this.redis = redis;
    this.clock = clock;
  }

  public BalanceView balances(UUID account, UUID customer) {
    BalanceView view = kept(account);
    if (view == null) {
      view = transaction.execute(status -> view(accountOf(account)));
      keep(view);
    }
    requireOwn(view.customerId(), customer);
    return view;
  }

  public List<Entry> entries(UUID account, UUID customer, Long before, int size) {
    return transaction.execute(
        status -> {
          requireOwn(accountOf(account).customerId(), customer);
          return database
              .sql(
                  """
                  select jsonb_build_object(
                           'id', e.id, 'at', e.at, 'bucketId', b.id, 'bucketKind', b.kind,
                           'unit', b.unit, 'kind', e.kind, 'granted', e.d_granted::text,
                           'used', e.d_used::text, 'reserved', e.d_reserved::text,
                           'refType', e.ref_type, 'refId', e.ref_id)
                    from bucket b
                   cross join lateral (
                         select * from balance_entry e
                          where e.tenant_id = b.tenant_id and e.bucket_id = b.id and e.id < :before
                          order by e.id desc
                          limit :size) e
                   where b.account_id = :account and b.kind <> 'CAP'
                   order by e.id desc
                   limit :size
                  """)
              .param("before", before == null ? Long.MAX_VALUE : before)
              .param("size", size)
              .param("account", account)
              .query(String.class)
              .list()
              .stream()
              .map(row -> Json.MAPPER.readValue(row, Entry.class))
              .toList();
        });
  }

  void forgetAfterwards(UUID account) {
    String key = key(account);
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            whenRedisAnswers(() -> redis.delete(key));
          }
        });
  }

  private Account accountOf(UUID account) {
    return book.look(account).orElseThrow(() -> new ChargingRefused(Reason.ACCOUNT_UNKNOWN));
  }

  private static void requireOwn(UUID owner, UUID customer) {
    if (customer != null && !customer.equals(owner)) {
      throw new ChargingRefused(Reason.ACCOUNT_UNKNOWN);
    }
  }

  private BalanceView view(Account account) {
    Instant now = clock.instant();
    Cycle.Running period = account.cycle().at(now);
    List<Bucket> buckets =
        book.living(account, now).stream()
            .filter(bucket -> bucket.kind() != Bucket.Kind.CAP)
            .toList();
    Map<UUID, String> names = lines.names(account.id());
    Map<UUID, String> offers = offers(account, buckets);
    return new BalanceView(
        account.id(),
        account.customerId(),
        account.kind(),
        account.currency(),
        period.start(),
        period.end(),
        buckets.stream().map(bucket -> share(bucket, names, offers)).toList());
  }

  private Map<UUID, String> offers(Account account, List<Bucket> buckets) {
    List<UUID> wanted = buckets.stream().map(Bucket::item).filter(Objects::nonNull).toList();
    Map<UUID, UUID> versions =
        lines.lines(account.id()).stream()
            .flatMap(line -> line.items().stream())
            .filter(item -> wanted.contains(item.itemId()))
            .collect(Collectors.toMap(Item::itemId, Item::offeringVersionId, (one, same) -> one));
    Function<UUID, Optional<Plan>> found = plans.among(versions.values());
    return versions.entrySet().stream()
        .collect(
            Collectors.toMap(
                Map.Entry::getKey,
                item -> found.apply(item.getValue()).map(Plan::name).orElse("")));
  }

  private static Share share(Bucket bucket, Map<UUID, String> names, Map<UUID, String> offers) {
    return new Share(
        bucket.id(),
        bucket.kind(),
        bucket.unit(),
        bucket.subscriptionId(),
        bucket.subscriptionId() == null ? null : names.get(bucket.subscriptionId()),
        bucket.item() == null ? null : offers.get(bucket.item()),
        bucket.ratingGroups(),
        bucket.granted(),
        bucket.used(),
        bucket.reserved(),
        bucket.free(),
        bucket.validFrom(),
        bucket.validTo());
  }

  private BalanceView kept(UUID account) {
    String[] found = new String[1];
    whenRedisAnswers(() -> found[0] = redis.opsForValue().get(key(account)));
    return found[0] == null ? null : Json.MAPPER.readValue(found[0], BalanceView.class);
  }

  private void keep(BalanceView view) {
    whenRedisAnswers(() -> redis.opsForValue().set(key(view.accountId()), Json.text(view), KEPT));
  }

  private void whenRedisAnswers(Runnable call) {
    if (clock.instant().isBefore(restingUntil)) {
      return;
    }
    try {
      call.run();
    } catch (DataAccessException outage) {
      restingUntil = clock.instant().plus(REST_AFTER_OUTAGE);
      LOG.warn("balances come from the database, Redis fails: {}", outage.getMessage());
    }
  }

  private static String key(UUID account) {
    return "cl:" + TenantContext.require() + ":bal:" + account;
  }
}
