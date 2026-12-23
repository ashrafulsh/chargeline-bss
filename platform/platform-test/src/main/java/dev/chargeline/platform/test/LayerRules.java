package dev.chargeline.platform.test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

public abstract class LayerRules {

  private static final JavaClasses PRODUCT_CLASSES =
      new ClassFileImporter()
          .withImportOption(new ImportOption.DoNotIncludeTests())
          .withImportOption(location -> !location.contains("platform-test"))
          .importPackages("dev.chargeline");

  @Test
  void domainStaysFrameworkFree() {
    ArchitectureRules.domainStaysFrameworkFree().check(PRODUCT_CLASSES);
  }

  @Test
  void innerLayersIgnoreAdapters() {
    ArchitectureRules.innerLayersIgnoreAdapters().check(PRODUCT_CLASSES);
  }

  @Test
  void domainHasNoFloatingPoint() {
    ArchitectureRules.domainHasNoFloatingPoint().check(PRODUCT_CLASSES);
  }

  @Test
  void onlyTheMessagingLibraryTalksToBrokers() {
    ArchitectureRules.onlyTheMessagingLibraryTalksToBrokers().check(PRODUCT_CLASSES);
  }

  @Test
  void everyEntryHasTenantSource() {
    ArchitectureRules.everyEntryHasTenantSource().check(PRODUCT_CLASSES);
  }

  @Test
  void everyEndpointIsGuarded() {
    ArchitectureRules.everyEndpointIsGuarded().check(PRODUCT_CLASSES);
  }
}
