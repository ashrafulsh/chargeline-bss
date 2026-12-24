package dev.chargeline.platform.web;

import dev.chargeline.platform.core.FieldCipher;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.core.Uuid7;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class TenantKeys {

  private enum Purpose {
    DATA,
    SEARCH
  }

  private record Stored(
      UUID id, Purpose purpose, int keyVersion, byte[] wrappedKey, String state) {}

  private record Keys(FieldCipher data, SecretKeySpec search) {}

  private record Loaded(TenantKeys by, UUID tenant, Keys keys)
      implements TransactionSynchronization {
    @Override
    public void afterCommit() {
      by.known.put(tenant, keys);
    }
  }

  private static final String MAC = "HmacSHA256";
  private static final int FIRST = 1;

  private final JdbcClient database;
  private final Clock clock;
  private final FieldCipher master;
  private final SecureRandom random = new SecureRandom();
  private final Map<UUID, Keys> known = new ConcurrentHashMap<>();

  public TenantKeys(JdbcClient database, Clock clock, String secretName, String masterKey) {
    this.database = database;
    this.clock = clock;
    this.master = new FieldCipher(FIRST, Map.of(FIRST, bytes(secretName, masterKey)));
  }

  public FieldCipher fields() {
    return current().data();
  }

  public byte[] token(String value) {
    try {
      Mac mac = Mac.getInstance(MAC);
      mac.init(current().search());
      return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
    } catch (GeneralSecurityException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private Keys current() {
    UUID tenant = TenantContext.require();
    Keys keys = known.get(tenant);
    return keys == null ? load(tenant) : keys;
  }

  private Keys load(UUID tenant) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("keys are read in the transaction that uses them");
    }
    for (TransactionSynchronization one : TransactionSynchronizationManager.getSynchronizations()) {
      if (one instanceof Loaded loaded && loaded.by() == this && loaded.tenant().equals(tenant)) {
        return loaded.keys();
      }
    }
    List<Stored> stored = stored();
    if (stored.isEmpty()) {
      create(tenant);
      stored = stored();
    }
    Keys keys = keys(tenant, stored);
    TransactionSynchronizationManager.registerSynchronization(new Loaded(this, tenant, keys));
    return keys;
  }

  private List<Stored> stored() {
    return database
        .sql(
            """
            select id, purpose, key_version, wrapped_key, state
              from tenant_key
             order by key_version desc
             limit 100
            """)
        .query(Stored.class)
        .list();
  }

  private void create(UUID tenant) {
    UUID data = Uuid7.at(clock.instant());
    UUID search = Uuid7.at(clock.instant());
    database
        .sql(
            """
            insert into tenant_key (id, tenant_id, purpose, key_version, wrapped_key)
            values (?, ?, 'DATA', 1, ?), (?, ?, 'SEARCH', 1, ?)
            on conflict do nothing
            """)
        .params(
            data,
            tenant,
            wrapped(place(tenant, data, Purpose.DATA, FIRST)),
            search,
            tenant,
            wrapped(place(tenant, search, Purpose.SEARCH, FIRST)))
        .update();
  }

  private byte[] wrapped(FieldCipher.Place place) {
    byte[] key = new byte[FieldCipher.KEY_BYTES];
    random.nextBytes(key);
    return master.seal(place, key);
  }

  private Keys keys(UUID tenant, List<Stored> stored) {
    Map<Integer, byte[]> data =
        stored.stream()
            .filter(key -> key.purpose() == Purpose.DATA)
            .collect(Collectors.toMap(Stored::keyVersion, key -> opened(tenant, key)));
    Stored search = active(stored, Purpose.SEARCH);
    return new Keys(
        new FieldCipher(active(stored, Purpose.DATA).keyVersion(), data),
        new SecretKeySpec(opened(tenant, search), MAC));
  }

  private byte[] opened(UUID tenant, Stored key) {
    return master.openBytes(
        place(tenant, key.id(), key.purpose(), key.keyVersion()), key.wrappedKey());
  }

  private static Stored active(List<Stored> stored, Purpose purpose) {
    return stored.stream()
        .filter(key -> key.purpose() == purpose && key.state().equals("ACTIVE"))
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("no active key for " + purpose));
  }

  private static FieldCipher.Place place(UUID tenant, UUID id, Purpose purpose, int version) {
    return new FieldCipher.Place(tenant, "tenant_key", purpose + " " + version, id);
  }

  private static byte[] bytes(String secretName, String masterKey) {
    try {
      byte[] key = HexFormat.of().parseHex(masterKey.strip());
      if (key.length == FieldCipher.KEY_BYTES) {
        return key;
      }
    } catch (IllegalArgumentException notHex) {
      throw unusable(secretName);
    }
    throw unusable(secretName);
  }

  private static IllegalStateException unusable(String secretName) {
    return new IllegalStateException(
        "The secret file "
            + secretName
            + " is missing or is not 64 hexadecimal digits. Run scripts/secrets.sh init.");
  }
}
