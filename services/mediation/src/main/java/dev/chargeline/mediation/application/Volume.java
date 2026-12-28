package dev.chargeline.mediation.application;

import dev.chargeline.mediation.domain.MediationRefused;
import dev.chargeline.mediation.domain.MediationRefused.Reason;
import dev.chargeline.platform.core.TenantContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class Volume {

  static final long LARGEST_FILE = 64L << 20;

  private static final Pattern UNFINISHED = Pattern.compile("incoming-.*\\.part|upload_.*\\.tmp");
  private static final Duration LONGEST_UPLOAD = Duration.ofHours(1);
  private static final Logger LOG = LoggerFactory.getLogger(Volume.class);

  record Stored(Path path, byte[] sha256, long size) implements AutoCloseable {

    @Override
    public void close() {
      try {
        Files.deleteIfExists(path);
      } catch (IOException stays) {
        LOG.warn("{} could not be deleted", path, stays);
      }
    }
  }

  private final Path root;

  Volume(@Value("${chargeline.mediation.volume}") Path root) throws IOException {
    this.root = Files.createDirectories(root.toAbsolutePath());
    try (Stream<Path> dead = Files.find(this.root, 2, Volume::isLeftBehind)) {
      dead.forEach(path -> new Stored(path, null, 0).close());
    }
  }

  private static boolean isLeftBehind(Path path, BasicFileAttributes about) {
    return about.isRegularFile()
        && UNFINISHED.matcher(path.getFileName().toString()).matches()
        && about.lastModifiedTime().toInstant().isBefore(Instant.now().minus(LONGEST_UPLOAD));
  }

  Stored receive(InputStream content) {
    Path path = null;
    try {
      path = Files.createTempFile(Files.createDirectories(folder()), "incoming-", ".part");
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      long size;
      try (var hashed = new DigestInputStream(content, digest)) {
        size = Files.copy(hashed, path, StandardCopyOption.REPLACE_EXISTING);
      }
      try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
        channel.force(true);
      }
      return new Stored(path, digest.digest(), size);
    } catch (IOException noRoom) {
      LOG.error("an uploaded file could not be stored", noRoom);
      if (path != null) {
        new Stored(path, null, 0).close();
      }
      throw new MediationRefused(Reason.STORAGE_FULL);
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }

  void keep(Stored stored) {
    try {
      Files.move(stored.path(), pathOf(stored.sha256()), StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException failed) {
      throw new UncheckedIOException(failed);
    }
  }

  InputStream open(byte[] sha256) throws IOException {
    return Files.newInputStream(pathOf(sha256));
  }

  private Path pathOf(byte[] sha256) {
    return folder().resolve(HexFormat.of().formatHex(sha256));
  }

  private Path folder() {
    return root.resolve(TenantContext.require().toString());
  }
}
