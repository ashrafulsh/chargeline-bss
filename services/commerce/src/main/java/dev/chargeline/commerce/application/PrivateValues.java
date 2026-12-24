package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.CustomerTable.SealedContact;
import dev.chargeline.commerce.domain.ContactKind;
import dev.chargeline.commerce.domain.ContactValue;
import dev.chargeline.commerce.domain.CustomerRules;
import dev.chargeline.commerce.domain.PostalAddress;
import dev.chargeline.platform.core.FieldCipher;
import dev.chargeline.platform.core.FieldCipher.Place;
import dev.chargeline.platform.core.FieldCipher.Unreadable;
import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantKeys;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

@Component
class PrivateValues {

  private static final String CUSTOMER = "customer";
  private static final String BIRTH_DATE = "birth_date_enc";
  private static final String DOCUMENT = "document_enc";
  private static final HexFormat HEX = HexFormat.of();

  private final TenantKeys keys;
  private final Counter unreadable;

  PrivateValues(TenantKeys keys, MeterRegistry metrics) {
    this.keys = keys;
    this.unreadable = metrics.counter("cl.field.unreadable");
  }

  byte[] sealedBirthDate(UUID customer, LocalDate date) {
    return date == null ? null : seal(CUSTOMER, BIRTH_DATE, customer, date.toString());
  }

  LocalDate birthDate(CustomerRow customer) {
    return customer.birthDate() == null
        ? null
        : LocalDate.parse(open(CUSTOMER, BIRTH_DATE, customer.id(), customer.birthDate()));
  }

  byte[] sealedDocument(UUID customer, String number) {
    return number == null ? null : seal(CUSTOMER, DOCUMENT, customer, number);
  }

  String document(CustomerRow customer) {
    return customer.document() == null
        ? null
        : open(CUSTOMER, DOCUMENT, customer.id(), customer.document());
  }

  byte[] documentToken(String number) {
    return number == null ? null : keys.token(CustomerRules.documentText(number));
  }

  byte[] token(ContactValue contact) {
    return keys.token(contact.searchText());
  }

  SealedContact sealed(UUID id, ContactValue contact, boolean primary) {
    boolean postal = contact.kind() == ContactKind.ADDRESS;
    String text = postal ? OfferTable.JSON.writeValueAsString(contact.address()) : contact.text();
    return new SealedContact(
        id,
        contact.kind().name(),
        HEX.formatHex(seal("contact_point", "value_enc", id, text)),
        postal ? null : HEX.formatHex(token(contact)),
        primary);
  }

  ContactValue contact(CustomerRow.Contact contact) {
    String text = open("contact_point", "value_enc", contact.id(), contact.value());
    return contact.kind() == ContactKind.ADDRESS
        ? new ContactValue(
            contact.kind(), null, OfferTable.JSON.readValue(text, PostalAddress.class))
        : new ContactValue(contact.kind(), text, null);
  }

  <T> Optional<T> ifReadable(Supplier<T> value) {
    try {
      return Optional.of(value.get());
    } catch (Unreadable lost) {
      return Optional.empty();
    }
  }

  private byte[] seal(String table, String column, UUID row, String text) {
    return fields().seal(place(table, column, row), text);
  }

  private String open(String table, String column, UUID row, byte[] sealed) {
    return counted(() -> fields().open(place(table, column, row), sealed));
  }

  private FieldCipher fields() {
    return keys.fields();
  }

  private <T> T counted(Supplier<T> reading) {
    try {
      return reading.get();
    } catch (Unreadable lost) {
      unreadable.increment();
      throw lost;
    }
  }

  private static Place place(String table, String column, UUID row) {
    return new Place(TenantContext.require(), table, column, row);
  }
}
