package dev.chargeline.platform.test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

public final class TestCertificates {

  public static final String SERVER = "server";
  public static final String CLIENT = "client";
  public static final String OTHER_CLIENT = "other-client";
  public static final String EXPIRED_CLIENT = "expired-client";
  public static final String STRANGER = "stranger";

  private static final String AUTHORITY = "authority";
  private static final String FALSE_AUTHORITY = "false-authority";

  private final Path folder;
  private final String password = UUID.randomUUID().toString();

  public TestCertificates(Path folder) throws Exception {
    this.folder = folder.toAbsolutePath();
    Files.createDirectories(folder);
    Files.deleteIfExists(keyStore());
    Files.deleteIfExists(trustStore());
    make(AUTHORITY, "-ext", "bc=ca:true", "-validity", "2");
    makeNamed(FALSE_AUTHORITY, AUTHORITY, "-ext", "bc=ca:true", "-validity", "2");
    make(
        SERVER,
        "-signer",
        AUTHORITY,
        "-validity",
        "2",
        "-ext",
        "san=dns:localhost,ip:127.0.0.1",
        "-ext",
        "eku=serverAuth");
    make(CLIENT, "-signer", AUTHORITY, "-validity", "2", "-ext", "eku=clientAuth");
    make(OTHER_CLIENT, "-signer", AUTHORITY, "-validity", "2", "-ext", "eku=clientAuth");
    make(
        EXPIRED_CLIENT,
        "-signer",
        AUTHORITY,
        "-startdate",
        "-3d",
        "-validity",
        "1",
        "-ext",
        "eku=clientAuth");
    make(STRANGER, "-signer", FALSE_AUTHORITY, "-validity", "2", "-ext", "eku=clientAuth");
    KeyStore trusted = KeyStore.getInstance("PKCS12");
    trusted.load(null, null);
    trusted.setCertificateEntry(AUTHORITY, open().getCertificate(AUTHORITY));
    try (var file = Files.newOutputStream(trustStore())) {
      trusted.store(file, password.toCharArray());
    }
  }

  public Path keyStore() {
    return folder.resolve("keys.p12");
  }

  public Path trustStore() {
    return folder.resolve("trusted.p12");
  }

  public String password() {
    return password;
  }

  public Path authorityFile() throws Exception {
    return write("authority.txt", "CERTIFICATE", open().getCertificate(AUTHORITY).getEncoded());
  }

  public Path certificateFile(String name) throws Exception {
    return write(
        name + "-certificate.txt", "CERTIFICATE", open().getCertificate(name).getEncoded());
  }

  public Path keyFile(String name) throws Exception {
    return write(
        name + "-key.txt", "PRIVATE KEY", open().getKey(name, password.toCharArray()).getEncoded());
  }

  public SSLContext contextOf(String client) throws Exception {
    KeyStore trusted = KeyStore.getInstance(trustStore().toFile(), password.toCharArray());
    TrustManagerFactory trust = TrustManagerFactory.getInstance("PKIX");
    trust.init(trusted);
    KeyManagerFactory keys = KeyManagerFactory.getInstance("PKIX");
    keys.init(only(client), password.toCharArray());
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
    return context;
  }

  private KeyStore only(String client) throws GeneralSecurityException, IOException {
    KeyStore store = KeyStore.getInstance("PKCS12");
    store.load(null, null);
    if (client != null) {
      Key key = open().getKey(client, password.toCharArray());
      Certificate[] chain = {open().getCertificate(client)};
      store.setKeyEntry(client, key, password.toCharArray(), chain);
    }
    return store;
  }

  private KeyStore open() throws GeneralSecurityException, IOException {
    return KeyStore.getInstance(keyStore().toFile(), password.toCharArray());
  }

  private Path write(String name, String label, byte[] content) throws IOException {
    String body = Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(content);
    return Files.writeString(
        folder.resolve(name),
        "-----BEGIN " + label + "-----\n" + body + "\n-----END " + label + "-----\n");
  }

  private void make(String name, String... options) throws Exception {
    makeNamed(name, name, options);
  }

  private void makeNamed(String name, String commonName, String... options) throws Exception {
    List<String> command =
        new ArrayList<>(
            List.of(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair",
                "-keystore",
                keyStore().toString(),
                "-storetype",
                "PKCS12",
                "-storepass:env",
                "STORE_PASSWORD",
                "-alias",
                name,
                "-dname",
                "CN=" + commonName,
                "-keyalg",
                "EC",
                "-groupname",
                "secp256r1"));
    command.addAll(List.of(options));
    ProcessBuilder keytool = new ProcessBuilder(command).redirectErrorStream(true);
    keytool.environment().put("STORE_PASSWORD", password);
    Process process = keytool.start();
    String output;
    try (InputStream stream = process.getInputStream()) {
      output = new String(stream.readAllBytes());
    }
    if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
      throw new IllegalStateException("keytool failed for " + name + ": " + output);
    }
  }
}
