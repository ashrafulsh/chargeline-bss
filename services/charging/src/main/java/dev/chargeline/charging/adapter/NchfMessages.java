package dev.chargeline.charging.adapter;

final class NchfMessages {

  private NchfMessages() {}

  record Report(String subscriberIdentifier, String tenantIdentifier) {}

  record Answer() {}
}
