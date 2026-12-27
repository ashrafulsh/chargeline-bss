package dev.chargeline.charging.domain;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;
import java.util.Set;

public final class NotifyAddress {

  private static final Set<String> SCHEMES = Set.of("http", "https");
  private static final int TEREDO = 0x20010000;

  private NotifyAddress() {}

  public static Optional<URI> below(String prefix, String address) {
    if (prefix == null || address == null) {
      return Optional.empty();
    }
    try {
      URI asked = new URI(address);
      return isBelow(asked, new URI(prefix)) ? Optional.of(asked) : Optional.empty();
    } catch (URISyntaxException unreadable) {
      return Optional.empty();
    }
  }

  private static boolean isBelow(URI asked, URI allowed) {
    return asked.getScheme() != null
        && SCHEMES.contains(asked.getScheme())
        && asked.getScheme().equals(allowed.getScheme())
        && asked.getHost() != null
        && asked.getHost().equals(allowed.getHost())
        && asked.getPort() == allowed.getPort()
        && asked.getRawUserInfo() == null
        && asked.getRawFragment() == null
        && asked.normalize().equals(asked)
        && !asked.getRawPath().contains("%")
        && !(asked.getRawPath() + "/").contains("/../")
        && (asked.getRawPath() + "/").startsWith(folder(allowed.getRawPath()));
  }

  private static String folder(String path) {
    return path.endsWith("/") ? path : path + "/";
  }

  public static boolean isNeverAllowed(InetAddress address) {
    return address.isAnyLocalAddress()
        || address.isLinkLocalAddress()
        || address.isMulticastAddress();
  }

  public static boolean isPublic(InetAddress address) {
    if (isNeverAllowed(address) || address.isLoopbackAddress() || address.isSiteLocalAddress()) {
      return false;
    }
    byte[] parts = address.getAddress();
    return address instanceof Inet4Address
        ? isPublicFour(parts[0] & 0xff, parts[1] & 0xff, parts[2] & 0xff)
        : isPublicSix(parts);
  }

  private static boolean isPublicFour(int first, int second, int third) {
    return first != 0
        && first < 224
        && !(first == 100 && second >= 64 && second < 128)
        && !(first == 192 && second == 0 && third == 0)
        && !(first == 198 && (second == 18 || second == 19));
  }

  private static boolean isPublicSix(byte[] parts) {
    int start =
        (parts[0] & 0xff) << 24
            | (parts[1] & 0xff) << 16
            | (parts[2] & 0xff) << 8
            | parts[3] & 0xff;
    boolean isGlobal = (parts[0] & 0xe0) == 0x20;
    boolean carriesFour = start == TEREDO || start >>> 16 == 0x2002;
    return isGlobal && !carriesFour;
  }
}
