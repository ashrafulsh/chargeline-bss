package dev.chargeline.rating;

public sealed interface Money permits Wallet, Bill {

  Money BILL = new Bill();
}
