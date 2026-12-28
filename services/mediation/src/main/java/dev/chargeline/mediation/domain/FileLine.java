package dev.chargeline.mediation.domain;

import java.math.BigInteger;
import java.util.Optional;
import java.util.stream.Stream;

public sealed interface FileLine {

  static boolean isPlain(String text) {
    return text.codePoints()
        .noneMatch(
            sign -> Character.isISOControl(sign) || Character.getType(sign) == Character.SURROGATE);
  }

  record Header(String format, String source, String sequence, String madeAt) implements FileLine {}

  record Usage(
      String recordId,
      String identifierKind,
      String identifier,
      String ratingGroup,
      String start,
      String seconds,
      String uplink,
      String downlink,
      String otherUnits,
      String network,
      String chargingId,
      String part,
      String last)
      implements FileLine {

    public BigInteger units() {
      return amounts().reduce(BigInteger.ZERO, BigInteger::add);
    }

    public BigInteger positiveUnits() {
      return amounts()
          .filter(amount -> amount.signum() > 0)
          .reduce(BigInteger.ZERO, BigInteger::add);
    }

    private Stream<BigInteger> amounts() {
      return Stream.of(uplink, downlink, otherUnits).map(WholeNumber::of).flatMap(Optional::stream);
    }
  }

  record Trailer(String records, String units) implements FileLine {}
}
