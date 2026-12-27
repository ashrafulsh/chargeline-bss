package dev.chargeline.charging.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class NotifyAddressTest {

  private static final String PREFIX = "https://smf.example:8443/notify";

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://smf.example:8443/notify",
        "https://smf.example:8443/notify/",
        "https://smf.example:8443/notify/session/4711",
        "https://smf.example:8443/notify?session=4711"
      })
  void anAddressBelowThePrefixIsTaken(String address) {
    assertThat(NotifyAddress.below(PREFIX, address)).hasToString("Optional[" + address + "]");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "/notify",
        "//smf.example:8443/notify",
        "https:smf.example:8443/notify",
        "https://smf.example/notify",
        "https://smf.example:8444/notify",
        "http://smf.example:8443/notify",
        "ftp://smf.example:8443/notify",
        "https://smf.example.evil:8443/notify",
        "https://smf.example@evil:8443/notify",
        "https://user@smf.example:8443/notify",
        "https://evil:8443/https://smf.example:8443/notify",
        "https://smf.example:8443",
        "https://smf.example:8443/",
        "https://smf.example:8443/notify-evil",
        "https://smf.example:8443/other",
        "https://smf.example:8443/notify/../admin",
        "https://smf.example:8443/notify/..",
        "https://smf.example:8443/notify/./x",
        "https://smf.example:8443/notify/%2e%2e/admin",
        "https://smf.example:8443/notify#there",
        "https://smf.example:8443/notify\\@evil",
        "https://smf.example:8443/notify /x",
        "https://smf.example:8443/notify\r\nHost: evil"
      })
  void anyOtherAddressIsRefused(String address) {
    assertThat(NotifyAddress.below(PREFIX, address)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "127.0.0.1, false",
    "127.8.8.8, false",
    "::1, false",
    "::ffff:127.0.0.1, false",
    "10.0.0.1, false",
    "172.16.0.1, false",
    "172.31.255.255, false",
    "172.32.0.1, true",
    "192.168.1.1, false",
    "100.64.0.1, false",
    "100.128.0.1, true",
    "198.18.0.1, false",
    "192.0.0.8, false",
    "240.0.0.1, false",
    "255.255.255.255, false",
    "0.1.2.3, false",
    "fc00::1, false",
    "fd12:3456::1, false",
    "64:ff9b::7f00:1, false",
    "2002:7f00:1::1, false",
    "2001:0:7f00:1::1, false",
    "2606:4700::1111, true",
    "8.8.8.8, true"
  })
  void onlyAPublicAddressIsPublic(String address, boolean isPublic) throws UnknownHostException {
    assertThat(NotifyAddress.isPublic(InetAddress.getByName(address))).isEqualTo(isPublic);
    assertThat(NotifyAddress.isNeverAllowed(InetAddress.getByName(address))).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "0.0.0.0",
        "::",
        "169.254.169.254",
        "::ffff:169.254.169.254",
        "fe80::1",
        "224.0.0.1",
        "ff02::1"
      })
  void someAddressesCannotBeAllowedByAnyList(String address) throws UnknownHostException {
    assertThat(NotifyAddress.isNeverAllowed(InetAddress.getByName(address))).isTrue();
    assertThat(NotifyAddress.isPublic(InetAddress.getByName(address))).isFalse();
  }
}
