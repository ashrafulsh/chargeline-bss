package dev.chargeline.rating;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption.DoNotIncludeTests;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class NoClockNoIoTest {

  private static final JavaClasses KERNEL =
      new ClassFileImporter()
          .withImportOption(new DoNotIncludeTests())
          .importPackages("dev.chargeline.rating");

  @Test
  void theKernelAsksNothingOutsideItsInput() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("java.io..", "java.nio..", "java.net..", "java.sql..", "javax..")
        .orShould()
        .dependOnClassesThat()
        .belongToAnyOf(Clock.class, System.class, Thread.class)
        .orShould()
        .callMethod(Instant.class, "now")
        .check(KERNEL);
  }

  @Test
  void theKernelRoundsInOneClassOnly() {
    noClasses()
        .that()
        .doNotHaveSimpleName("Rounding")
        .should()
        .dependOnClassesThat()
        .belongToAnyOf(RoundingMode.class)
        .check(KERNEL);
  }
}
