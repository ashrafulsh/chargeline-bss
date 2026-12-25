package dev.chargeline.rating;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

record Room(long units, Shortage shortage) {

  private static final Comparator<Room> STRICTEST =
      Comparator.comparingLong(Room::units).thenComparing(Room::shortage);

  static Room of(Tariff tariff, Money money, List<Limit> limits, long wanted) {
    PriceRule price = tariff.price();
    long counter = tariff.counter().units();
    Stream<Room> stops =
        limits.stream()
            .filter(limit -> !limit.lifted())
            .map(
                limit ->
                    new Room(
                        price.unitsWithin(counter, wanted, limit.free(), price.net()),
                        limit.kind().shortage()));
    long paid =
        switch (money) {
          case Wallet wallet ->
              price.unitsWithin(counter, wanted, wallet.available(), price.gross());
          case Bill _ -> wanted;
        };
    return Stream.concat(stops, Stream.of(new Room(paid, Shortage.FUNDS)))
        .min(STRICTEST)
        .orElseThrow();
  }
}
