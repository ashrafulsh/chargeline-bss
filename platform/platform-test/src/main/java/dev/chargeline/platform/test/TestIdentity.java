package dev.chargeline.platform.test;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

public final class TestIdentity {

  public static final UUID LARKFIELD = UUID.fromString("0197a000-0000-7000-8000-00000000000a");
  public static final UUID QUILLON = UUID.fromString("0197a000-0000-7000-8000-00000000000b");
  public static final UUID CLOSED = UUID.fromString("0197a000-0000-7000-8000-00000000000c");

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

  private final HttpServer server;
  private final Map<String, KeyPair> published = new HashMap<>();
  private String current;

  private TestIdentity(HttpServer server) {
    this.server = server;
  }

  static TestIdentity start() {
    try {
      InetSocketAddress anyPort = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
      TestIdentity identity = new TestIdentity(HttpServer.create(anyPort, 0));
      identity.rotateKey();
      identity.server.createContext(
          "/keys",
          exchange -> {
            byte[] keys = JSON.writeValueAsBytes(Map.of("keys", identity.publicKeys()));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, keys.length);
            try (exchange) {
              exchange.getResponseBody().write(keys);
            }
          });
      identity.server.start();
      return identity;
    } catch (IOException refused) {
      throw new UncheckedIOException(refused);
    }
  }

  public String issuer() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/chargeline";
  }

  public String keysAddress() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/keys";
  }

  public synchronized void rotateKey() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      current = UUID.randomUUID().toString();
      published.put(current, generator.generateKeyPair());
    } catch (GeneralSecurityException missing) {
      throw new IllegalStateException(missing);
    }
  }

  public String staff(UUID tenant, String... roles) {
    return token(Map.of("tenant_id", tenant.toString(), "roles", List.of(roles)));
  }

  public String withoutTenant(String... roles) {
    return token(Map.of("roles", List.of(roles)));
  }

  public String token(Map<String, Object> changes) {
    return sign(Map.of("alg", "RS256", "typ", "JWT", "kid", currentKey()), claims(changes));
  }

  public String unsigned(Map<String, Object> changes) {
    return part(Map.of("alg", "none", "typ", "JWT")) + "." + part(claims(changes)) + ".";
  }

  public String signedByAStranger(Map<String, Object> changes) {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      return sign(
          Map.of("alg", "RS256", "typ", "JWT", "kid", currentKey()),
          claims(changes),
          generator.generateKeyPair());
    } catch (GeneralSecurityException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private synchronized String currentKey() {
    return current;
  }

  private Map<String, Object> claims(Map<String, Object> changes) {
    Instant now = Instant.now();
    Map<String, Object> claims = new HashMap<>();
    claims.put("iss", issuer());
    claims.put("aud", "chargeline-api");
    claims.put("preferred_username", "test.person");
    claims.put("sub", UUID.randomUUID().toString());
    claims.put("iat", now.getEpochSecond());
    claims.put("exp", now.plus(Duration.ofHours(1)).getEpochSecond());
    claims.putAll(changes);
    return claims;
  }

  private synchronized List<Map<String, String>> publicKeys() {
    return published.entrySet().stream()
        .map(
            key -> {
              RSAPublicKey open = (RSAPublicKey) key.getValue().getPublic();
              return Map.of(
                  "kty",
                  "RSA",
                  "use",
                  "sig",
                  "alg",
                  "RS256",
                  "kid",
                  key.getKey(),
                  "n",
                  number(open.getModulus()),
                  "e",
                  number(open.getPublicExponent()));
            })
        .toList();
  }

  private synchronized String sign(Map<String, Object> header, Map<String, Object> claims) {
    return sign(header, claims, published.get(current));
  }

  private static String sign(Map<String, Object> header, Map<String, Object> claims, KeyPair key) {
    try {
      String content = part(header) + "." + part(claims);
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(key.getPrivate());
      signature.update(content.getBytes(StandardCharsets.US_ASCII));
      return content + "." + BASE64.encodeToString(signature.sign());
    } catch (GeneralSecurityException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private static String part(Map<String, Object> content) {
    return BASE64.encodeToString(JSON.writeValueAsBytes(content));
  }

  private static String number(BigInteger value) {
    byte[] bytes = value.toByteArray();
    int sign = bytes[0] == 0 ? 1 : 0;
    return BASE64.encodeToString(java.util.Arrays.copyOfRange(bytes, sign, bytes.length));
  }
}
