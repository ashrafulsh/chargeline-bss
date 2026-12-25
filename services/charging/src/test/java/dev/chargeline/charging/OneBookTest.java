package dev.chargeline.charging;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class OneBookTest {

  private static final String PACKAGE = "dev.chargeline.charging.application.";

  @Test
  void onlyTheBookTouchesTheTableOfBuckets() {
    noClasses()
        .that()
        .haveNameNotMatching(".*\\.(BalanceBook|BucketTable)(\\$.*)?")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName(PACKAGE + "BucketTable")
        .check(
            new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("dev.chargeline.charging"));
  }
}
