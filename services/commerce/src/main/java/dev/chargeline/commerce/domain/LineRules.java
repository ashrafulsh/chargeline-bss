package dev.chargeline.commerce.domain;

import dev.chargeline.commerce.domain.LineItem.Offer;
import dev.chargeline.commerce.domain.OfferVersion.Sale;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

public final class LineRules {

  public record Buyer(AccountKind account, CustomerSegment segment, SalesChannel channel) {}

  public record Parts(UUID numberId, UUID simId, String accessRef) {}

  private static final Pattern ACCESS = Pattern.compile("[A-Za-z0-9-]{1,40}");
  private static final String OFFER = "/offeringVersionId";
  private static final String NUMBER = "/numberId";
  private static final String SIM = "/simId";
  private static final String ACCESS_REF = "/accessRef";

  private LineRules() {}

  public static List<Fault> onANewLine(
      OfferVersion version, Parts parts, Buyer buyer, Instant now) {
    List<Fault> faults = notSellable(version, buyer, now);
    if (!faults.isEmpty()) {
      return faults;
    }
    if (!isAPlanFor(buyer, version.kind())) {
      return wrongKind("This offer does not fit the kind of the account.");
    }
    return version.kind() == OfferKind.BROADBAND ? broadband(parts) : mobile(parts);
  }

  public static List<Fault> onAPlanChange(
      OfferVersion version, Offer running, Buyer buyer, Instant now) {
    List<Fault> faults = notSellable(version, buyer, now);
    if (!faults.isEmpty()) {
      return faults;
    }
    if (running == null) {
      return List.of();
    }
    if (version.kind() != running.kind()) {
      return wrongKind("A line changes to an offer of the same kind.");
    }
    return version.id().equals(running.versionId())
        ? List.of(new Fault("offer.same", OFFER, "The line has this offer already."))
        : List.of();
  }

  public static List<Fault> onAnAddOn(OfferVersion version, Buyer buyer, Instant now) {
    List<Fault> faults = notSellable(version, buyer, now);
    return faults.isEmpty() && version.kind() != OfferKind.ADDON
        ? wrongKind("This offer is not an add-on.")
        : faults;
  }

  public static List<Fault> onAnEnd(LocalDate lastDay, LocalDate today) {
    if (lastDay == null) {
      return List.of();
    }
    if (lastDay.isBefore(today)) {
      return List.of(new Fault("on.past", "/on", "The last day is today or later."));
    }
    return lastDay.isAfter(today.plusYears(1))
        ? List.of(new Fault("on.too-late", "/on", "The last day is within one year."))
        : List.of();
  }

  private static List<Fault> notSellable(OfferVersion version, Buyer buyer, Instant now) {
    boolean onSale =
        version != null
            && Sale.of(version.state(), version.terms().sellableFrom(), version.sellableTo(), now)
                == Sale.ON_SALE
            && version.terms().channels().contains(buyer.channel())
            && version.terms().segments().contains(buyer.segment());
    return onSale
        ? List.of()
        : List.of(
            new Fault(
                "offer.not-sellable", OFFER, "This offer is not on sale for this customer now."));
  }

  private static boolean isAPlanFor(Buyer buyer, OfferKind kind) {
    return switch (kind) {
      case POSTPAID, BROADBAND -> buyer.account() == AccountKind.POSTPAID;
      case PREPAID -> buyer.account() == AccountKind.PREPAID;
      case ADDON -> false;
    };
  }

  private static List<Fault> wrongKind(String detail) {
    return List.of(new Fault("offer.wrong-kind", OFFER, detail));
  }

  private static List<Fault> mobile(Parts parts) {
    List<Fault> faults = new ArrayList<>();
    if (parts.numberId() == null) {
      faults.add(new Fault("number.missing", NUMBER, "A mobile line needs a phone number."));
    }
    if (parts.simId() == null) {
      faults.add(new Fault("sim.missing", SIM, "A mobile line needs a SIM card."));
    }
    if (parts.accessRef() != null) {
      faults.add(new Fault("access.not-needed", ACCESS_REF, "A mobile line has no fixed access."));
    }
    return faults;
  }

  static boolean isAccess(String text) {
    return ACCESS.matcher(text).matches();
  }

  private static List<Fault> broadband(Parts parts) {
    List<Fault> faults = new ArrayList<>();
    if (parts.accessRef() == null) {
      faults.add(new Fault("access.missing", ACCESS_REF, "A fixed line needs its access."));
    } else if (!isAccess(parts.accessRef())) {
      faults.add(
          new Fault("access.invalid", ACCESS_REF, "Use 1 to 40 letters, digits or hyphens."));
    }
    if (parts.numberId() != null) {
      faults.add(new Fault("number.not-needed", NUMBER, "A fixed line has no phone number."));
    }
    if (parts.simId() != null) {
      faults.add(new Fault("sim.not-needed", SIM, "A fixed line has no SIM card."));
    }
    return faults;
  }
}
