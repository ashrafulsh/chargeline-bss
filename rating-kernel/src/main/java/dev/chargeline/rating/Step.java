package dev.chargeline.rating;

public sealed interface Step permits FromAllowance, FromWallet, OnTheBill, Unfunded {

  long units();
}
