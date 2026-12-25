package dev.chargeline.rating;

import java.util.UUID;

public sealed interface Hold permits UnitHold, MoneyHold {

  UUID bucket();
}
