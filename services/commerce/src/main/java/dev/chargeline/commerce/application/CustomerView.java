package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.ContactKind;
import dev.chargeline.commerce.domain.CustomerKind;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.CustomerState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CustomerView(
    UUID id,
    long version,
    CustomerKind kind,
    String name,
    CustomerSegment segment,
    CustomerState state,
    UUID parentId,
    String parentName,
    Veil birthDate,
    Veil document,
    List<Contact> contacts,
    List<BillingAccount> accounts,
    Instant createdAt,
    Instant closedAt,
    Instant erasedAt) {

  public enum Veil {
    HIDDEN,
    UNREADABLE
  }

  public record Contact(
      UUID id,
      ContactKind kind,
      String shown,
      boolean unreadable,
      boolean primary,
      Instant verifiedAt) {}
}
