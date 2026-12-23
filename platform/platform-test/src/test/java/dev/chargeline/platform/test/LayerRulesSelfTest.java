package dev.chargeline.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import dev.chargeline.fixture.adapter.ControllerWithoutSource;
import dev.chargeline.fixture.adapter.EntriesWithSource;
import dev.chargeline.fixture.adapter.GuardedEndpoints;
import dev.chargeline.fixture.adapter.ListenersWithoutSource;
import dev.chargeline.fixture.adapter.PlatformEndpointWithoutGuard;
import dev.chargeline.fixture.adapter.SomeAdapter;
import dev.chargeline.fixture.application.ApplicationSendingToKafka;
import dev.chargeline.fixture.application.ApplicationUsingAdapter;
import dev.chargeline.fixture.domain.CleanDomain;
import dev.chargeline.fixture.domain.DomainCallingDoubleValue;
import dev.chargeline.fixture.domain.DomainReturningDouble;
import dev.chargeline.fixture.domain.DomainUsingSpring;
import dev.chargeline.fixture.domain.DomainWithDoubleArray;
import dev.chargeline.fixture.domain.DomainWithDoubleField;
import dev.chargeline.fixture.domain.DomainWithFloatParameter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LayerRulesSelfTest {

  @Test
  void findsFrameworkImportInDomain() {
    assertViolated(ArchitectureRules.domainStaysFrameworkFree(), DomainUsingSpring.class);
  }

  @Test
  void findsAdapterUsedByApplication() {
    assertViolated(
        ArchitectureRules.innerLayersIgnoreAdapters(),
        ApplicationUsingAdapter.class,
        SomeAdapter.class);
  }

  @Test
  void findsABrokerUsedOutsideTheMessagingLibrary() {
    ArchRule rule = ArchitectureRules.onlyTheMessagingLibraryTalksToBrokers();
    assertViolated(rule, ApplicationSendingToKafka.class);
    assertThat(violated(rule, ApplicationUsingAdapter.class)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      classes = {
        DomainWithDoubleField.class,
        DomainWithDoubleArray.class,
        DomainWithFloatParameter.class,
        DomainReturningDouble.class,
        DomainCallingDoubleValue.class
      })
  void findsFloatingPointInDomain(Class<?> offender) {
    assertViolated(ArchitectureRules.domainHasNoFloatingPoint(), offender);
  }

  @ParameterizedTest
  @ValueSource(classes = {ControllerWithoutSource.class, ListenersWithoutSource.class})
  void findsEntryWithoutTenantSource(Class<?> offender) {
    assertViolated(ArchitectureRules.everyEntryHasTenantSource(), offender);
  }

  @Test
  void acceptsEntriesWithTenantSource() {
    assertThat(violated(ArchitectureRules.everyEntryHasTenantSource(), EntriesWithSource.class))
        .isFalse();
  }

  @ParameterizedTest
  @ValueSource(classes = {EntriesWithSource.class, PlatformEndpointWithoutGuard.class})
  void findsEndpointWithoutPermission(Class<?> offender) {
    assertViolated(ArchitectureRules.everyEndpointIsGuarded(), offender);
  }

  @Test
  void acceptsGuardedAndOpenEndpoints() {
    assertThat(violated(ArchitectureRules.everyEndpointIsGuarded(), GuardedEndpoints.class))
        .isFalse();
  }

  @Test
  void acceptsCleanDomain() {
    assertThat(violated(ArchitectureRules.domainStaysFrameworkFree(), CleanDomain.class)).isFalse();
    assertThat(violated(ArchitectureRules.domainHasNoFloatingPoint(), CleanDomain.class)).isFalse();
  }

  private static void assertViolated(ArchRule rule, Class<?>... classes) {
    assertThat(violated(rule, classes)).isTrue();
  }

  private static boolean violated(ArchRule rule, Class<?>... classes) {
    return rule.evaluate(new ClassFileImporter().importClasses(classes)).hasViolation();
  }
}
