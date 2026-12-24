package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.ContactKind;
import dev.chargeline.commerce.domain.CustomerKind;
import dev.chargeline.commerce.domain.CustomerSegment;
import dev.chargeline.commerce.domain.CustomerState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

record CustomerRow(
    UUID id,
    long version,
    CustomerKind kind,
    String name,
    CustomerSegment segment,
    CustomerState state,
    UUID parentId,
    String parentName,
    byte[] birthDate,
    byte[] document,
    byte[] documentToken,
    List<Contact> contacts,
    List<BillingAccount> accounts,
    Instant createdAt,
    Instant closedAt,
    Instant erasedAt) {

  record Contact(UUID id, ContactKind kind, byte[] value, boolean primary, Instant verifiedAt) {}
}
