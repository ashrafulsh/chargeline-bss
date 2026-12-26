package dev.chargeline.charging.adapter;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.chargeline.charging.adapter.NchfRefused.Cause;
import dev.chargeline.charging.application.NetworkClients;
import dev.chargeline.charging.domain.UsageReport;
import dev.chargeline.charging.domain.UsageReport.Anomaly;
import dev.chargeline.charging.domain.UsageReport.Client;
import dev.chargeline.charging.domain.UsageReport.Container;
import dev.chargeline.charging.domain.UsageReport.Group;
import dev.chargeline.charging.domain.UsageReport.Kind;
import dev.chargeline.charging.domain.Verdict;
import dev.chargeline.charging.domain.Verdict.GroupResult;
import dev.chargeline.charging.domain.Verdict.Quota;
import dev.chargeline.rating.RatingGroup;
import dev.chargeline.rating.UsageUnit;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

final class NchfMessages {

  private static final long MOST_UNITS = 1L << 53;
  private static final long MOST_32_BITS = (1L << 32) - 1;
  private static final int MOST_GROUPS = 20;
  private static final int MOST_CONTAINERS = 100;
  private static final int LONGEST_SUBSCRIBER = 140;
  private static final int LONGEST_CHARGING_ID = 60;
  private static final int LONGEST_NOTIFY = 300;
  private static final int HOLDING_SECONDS = 900;

  private NchfMessages() {}

  record Report(
      String subscriberIdentifier,
      String tenantIdentifier,
      Long chargingId,
      NetworkFunction nfConsumerIdentification,
      OffsetDateTime invocationTimeStamp,
      Long invocationSequenceNumber,
      Boolean retransmissionIndicator,
      Boolean oneTimeEvent,
      EventType oneTimeEventType,
      String notifyUri,
      List<Usage> multipleUnitUsage,
      @JsonProperty("pDUSessionChargingInformation") PduSession pduSession) {

    Kind opening() {
      return Boolean.TRUE.equals(oneTimeEvent) ? Kind.EVENT : Kind.CREATE;
    }

    UsageReport read(Kind kind, UUID session, NetworkClients.Client client) {
      require(nfConsumerIdentification != null);
      require(nfConsumerIdentification.nodeFunctionality() != null);
      require(invocationTimeStamp != null);
      require(isWithin(invocationSequenceNumber, MOST_32_BITS));
      require(kind != Kind.CREATE || invocationSequenceNumber <= 1);
      require(kind == Kind.EVENT || !Boolean.TRUE.equals(oneTimeEvent));
      require(kind != Kind.EVENT || oneTimeEventType != null);
      require(session != null || subscriberIdentifier != null);
      require(isShort(subscriberIdentifier, LONGEST_SUBSCRIBER));
      require(isShort(notifyUri, LONGEST_NOTIFY));
      require(notifyUri == null || isBelow(notifyUri, client.notifyPrefix()));
      List<Usage> usages = multipleUnitUsage == null ? List.of() : multipleUnitUsage;
      require(usages.size() <= MOST_GROUPS && usages.stream().allMatch(Objects::nonNull));
      Instant sent = invocationTimeStamp.toInstant();
      Set<Anomaly> anomalies = EnumSet.noneOf(Anomaly.class);
      List<Group> groups = usages.stream().map(usage -> usage.read(sent, anomalies)).toList();
      require(groups.stream().map(Group::code).distinct().count() == groups.size());
      require(
          kind != Kind.EVENT
              || !groups.isEmpty() && groups.stream().noneMatch(group -> group.used().isEmpty()));
      return new UsageReport(
          kind,
          session,
          new Client(client.id(), client.filesToo(), client.redirectTo()),
          subscriberIdentifier,
          invocationSequenceNumber,
          sent,
          Boolean.TRUE.equals(retransmissionIndicator),
          idOfCharging(),
          notifyUri,
          groups,
          anomalies);
    }

    private String idOfCharging() {
      if (pduSession != null && pduSession.smfChargingId() != null) {
        require(!pduSession.smfChargingId().isEmpty());
        require(isShort(pduSession.smfChargingId(), LONGEST_CHARGING_ID));
        return pduSession.smfChargingId();
      }
      Long number =
          pduSession != null && pduSession.chargingId() != null
              ? pduSession.chargingId()
              : chargingId;
      require(number == null || isWithin(number, MOST_32_BITS));
      return number == null ? null : number.toString();
    }
  }

  enum EventType {
    IEC,
    PEC
  }

  record NetworkFunction(String nodeFunctionality) {}

  record PduSession(Long chargingId, @JsonProperty("sMFchargingId") String smfChargingId) {}

  record Usage(Long ratingGroup, Asked requestedUnit, List<Used> usedUnitContainer) {

    Group read(Instant sent, Set<Anomaly> anomalies) {
      require(isWithin(ratingGroup, Integer.MAX_VALUE));
      int code = ratingGroup.intValue();
      UsageUnit unit = unitOf(code);
      List<Used> containers = usedUnitContainer == null ? List.of() : usedUnitContainer;
      require(containers.size() <= MOST_CONTAINERS);
      require(containers.stream().allMatch(Objects::nonNull));
      Set<Long> numbers = new HashSet<>();
      List<Container> used =
          containers.stream()
              .map(
                  one -> {
                    require(isWithin(one.localSequenceNumber(), Long.MAX_VALUE));
                    require(numbers.add(one.localSequenceNumber()));
                    Long units = one.units(unit, anomalies);
                    return new Container(
                        one.localSequenceNumber(),
                        units == null ? 0 : units,
                        one.triggerTimestamp() == null ? sent : one.triggerTimestamp().toInstant(),
                        one.triggerTimestamp() != null);
                  })
              .toList();
      require(
          used.stream()
                  .mapToLong(Container::units)
                  .mapToObj(Long::valueOf)
                  .reduce(0L, (sum, units) -> Math.min(MOST_UNITS + 1, sum + units))
              <= MOST_UNITS);
      return new Group(
          code,
          requestedUnit != null,
          requestedUnit == null ? null : requestedUnit.units(unit),
          used);
    }

    private static UsageUnit unitOf(int code) {
      for (RatingGroup group : RatingGroup.values()) {
        if (group.code() == code) {
          return group.unit();
        }
      }
      return UsageUnit.BYTES;
    }
  }

  record Asked(
      Long time,
      Long totalVolume,
      Long uplinkVolume,
      Long downlinkVolume,
      Long serviceSpecificUnits) {

    Long units(UsageUnit unit) {
      return amount(unit, time, totalVolume, uplinkVolume, downlinkVolume, serviceSpecificUnits);
    }
  }

  record Used(
      Long localSequenceNumber,
      OffsetDateTime triggerTimestamp,
      Long time,
      Long totalVolume,
      Long uplinkVolume,
      Long downlinkVolume,
      Long serviceSpecificUnits) {

    Long units(UsageUnit unit, Set<Anomaly> anomalies) {
      Long units =
          amount(unit, time, totalVolume, uplinkVolume, downlinkVolume, serviceSpecificUnits);
      if (totalVolume != null
          && (uplinkVolume != null || downlinkVolume != null)
          && sum(uplinkVolume, downlinkVolume) != totalVolume) {
        anomalies.add(Anomaly.TOTAL_DIFFERS);
      }
      return units;
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Answer(
      Instant invocationTimeStamp,
      long invocationSequenceNumber,
      Invocation invocationResult,
      List<UnitInformation> multipleUnitInformation) {

    static Answer of(Verdict verdict) {
      return new Answer(
          verdict.at(),
          verdict.sequence(),
          new Invocation(verdict.prepaid() ? "RETRY_AND_TERMINATE" : "CONTINUE"),
          verdict.groups().stream().map(UnitInformation::of).toList());
    }
  }

  record Invocation(String failureHandling) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record UnitInformation(
      int ratingGroup,
      String resultCode,
      Granted grantedUnit,
      Integer validityTime,
      Integer quotaHoldingTime,
      Long timeQuotaThreshold,
      Long volumeQuotaThreshold,
      FinalUnits finalUnitIndication) {

    static UnitInformation of(GroupResult result) {
      String code = result.code().name();
      Quota quota = result.quota();
      if (quota == null) {
        return new UnitInformation(result.ratingGroup(), code, null, null, null, null, null, null);
      }
      UsageUnit unit = Usage.unitOf(result.ratingGroup());
      return new UnitInformation(
          result.ratingGroup(),
          code,
          Granted.of(unit, quota.units()),
          quota.validitySeconds(),
          HOLDING_SECONDS,
          unit == UsageUnit.SECONDS ? quota.threshold() : null,
          unit == UsageUnit.BYTES ? quota.threshold() : null,
          quota.last() ? FinalUnits.of(quota.redirectTo()) : null);
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Granted(Long time, Long totalVolume, Long serviceSpecificUnits) {

    static Granted of(UsageUnit unit, long units) {
      return switch (unit) {
        case SECONDS -> new Granted(units, null, null);
        case BYTES -> new Granted(null, units, null);
        case ITEMS -> new Granted(null, null, units);
      };
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record FinalUnits(String finalUnitAction, Redirect redirectServer) {

    static FinalUnits of(String address) {
      return address == null
          ? new FinalUnits("TERMINATE", null)
          : new FinalUnits("REDIRECT", new Redirect("URL", address));
    }
  }

  record Redirect(String redirectAddressType, String redirectServerAddress) {}

  private static Long amount(
      UsageUnit unit, Long time, Long total, Long uplink, Long downlink, Long items) {
    require(time == null || isWithin(time, MOST_32_BITS));
    for (Long units : new Long[] {total, uplink, downlink, items}) {
      require(units == null || isWithin(units, MOST_UNITS));
    }
    Long amount =
        switch (unit) {
          case SECONDS -> time;
          case ITEMS -> items;
          case BYTES -> total != null ? total : bothWays(uplink, downlink);
        };
    require(amount == null || amount <= MOST_UNITS);
    return amount;
  }

  private static Long bothWays(Long uplink, Long downlink) {
    return uplink == null && downlink == null ? null : Long.valueOf(sum(uplink, downlink));
  }

  private static long sum(Long one, Long other) {
    return (one == null ? 0 : one) + (other == null ? 0 : other);
  }

  private static boolean isBelow(String address, String prefix) {
    try {
      URI asked = new URI(address);
      URI allowed = new URI(prefix);
      return asked.getScheme() != null
          && asked.getScheme().equals(allowed.getScheme())
          && asked.getHost() != null
          && asked.getHost().equals(allowed.getHost())
          && asked.getPort() == allowed.getPort()
          && asked.getRawUserInfo() == null
          && asked.normalize().equals(asked)
          && !asked.getRawPath().contains("%")
          && !(asked.getRawPath() + "/").contains("/../")
          && asked.getRawPath().startsWith(allowed.getRawPath());
    } catch (URISyntaxException unreadable) {
      return false;
    }
  }

  private static boolean isWithin(Long number, long most) {
    return number != null && number >= 0 && number <= most;
  }

  private static boolean isShort(String text, int longest) {
    return text == null || text.length() <= longest && text.indexOf('\0') < 0;
  }

  private static void require(boolean holds) {
    if (!holds) {
      throw new NchfRefused(Cause.CHARGING_FAILED);
    }
  }
}
