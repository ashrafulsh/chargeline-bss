package dev.chargeline.commerce.application;

import dev.chargeline.commerce.domain.StaffMember;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface StaffLogins {

  record Entry(StaffMember.Login login, boolean enabled) {}

  record Page(List<Entry> entries, boolean more) {}

  Page page(UUID tenant, int first, int size);

  Optional<StaffMember> find(UUID tenant, UUID id);

  boolean hasOpenAdministrator(UUID tenant, UUID besides);

  UUID create(UUID tenant, StaffMember member, String password);

  void apply(UUID id, Boolean enabled, Set<String> roles);

  boolean removeUnfinished(UUID tenant, String username, Instant createdBefore);

  void delete(UUID id);
}
