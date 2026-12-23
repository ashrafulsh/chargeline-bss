package dev.chargeline.insight.application;

import dev.chargeline.insight.domain.ChainWalk.Head;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class Anchors {

  private final Path folder;
  private final Verifications chains;
  private final TenantDirectory tenants;
  private final Clock clock;

  Anchors(
      @Value("${chargeline.insight.anchors}") Path folder,
      Verifications chains,
      TenantDirectory tenants,
      Clock clock) {
    this.folder = folder;
    this.chains = chains;
    this.tenants = tenants;
    this.clock = clock;
  }

  public void write() {
    Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
    StringBuilder lines = new StringBuilder("\n");
    for (Optional<UUID> tenant = tenants.after(new UUID(0, 0));
        tenant.isPresent();
        tenant = tenants.after(tenant.get())) {
      UUID operator = tenant.get();
      List<Head> heads = TenantContext.call(operator, chains::heads);
      heads.forEach(
          head ->
              lines
                  .append(
                      String.join(
                          " ",
                          now.toString(),
                          operator.toString(),
                          head.service(),
                          String.valueOf(head.seq()),
                          head.hash()))
                  .append('\n'));
    }
    try {
      Files.createDirectories(folder);
      try (FileChannel file =
          FileChannel.open(
              folder.resolve(now.atOffset(ZoneOffset.UTC).toLocalDate() + ".txt"),
              StandardOpenOption.CREATE,
              StandardOpenOption.APPEND)) {
        ByteBuffer text = StandardCharsets.US_ASCII.encode(CharBuffer.wrap(lines));
        while (text.hasRemaining()) {
          file.write(text);
        }
        file.force(true);
      }
    } catch (IOException refused) {
      throw new UncheckedIOException(refused);
    }
  }
}
