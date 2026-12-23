package dev.chargeline.platform.test;

import static com.tngtech.archunit.base.DescribedPredicate.anyElementThat;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noCodeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget.CodeUnitAccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import java.util.Set;

public final class ArchitectureRules {

  private static final String DOMAIN = "dev.chargeline.*.domain..";
  private static final String APPLICATION = "dev.chargeline.*.application..";
  private static final String ADAPTER = "dev.chargeline.*.adapter..";
  private static final String KERNEL = "dev.chargeline.rating..";
  private static final String CORE = "dev.chargeline.platform.core..";
  private static final String[] EXACT_ARITHMETIC = {DOMAIN, KERNEL, CORE};
  private static final Set<String> FLOATING_POINT_NAMES =
      Set.of("double", "float", "java.lang.Double", "java.lang.Float");
  private static final DescribedPredicate<JavaClass> FLOATING_POINT_TYPE =
      DescribedPredicate.describe(
          "a floating point type",
          type -> FLOATING_POINT_NAMES.contains(type.getBaseComponentType().getName()));
  private static final DescribedPredicate<JavaAccess<?>> USES_FLOATING_POINT =
      DescribedPredicate.describe(
          "target takes or returns a floating point value",
          access ->
              access.getTarget() instanceof CodeUnitAccessTarget target
                  && (FLOATING_POINT_TYPE.test(target.getRawReturnType())
                      || target.getRawParameterTypes().stream().anyMatch(FLOATING_POINT_TYPE)));

  private ArchitectureRules() {}

  public static ArchRule domainStaysFrameworkFree() {
    return classes()
        .that()
        .resideInAnyPackage(DOMAIN, KERNEL)
        .should()
        .onlyDependOnClassesThat(resideInAnyPackage("java..", CORE, KERNEL, DOMAIN))
        .allowEmptyShould(true);
  }

  public static ArchRule innerLayersIgnoreAdapters() {
    return noClasses()
        .that()
        .resideInAnyPackage(DOMAIN, APPLICATION)
        .should()
        .dependOnClassesThat()
        .resideInAPackage(ADAPTER)
        .allowEmptyShould(true);
  }

  public static ArchRule domainHasNoFloatingPoint() {
    ArchRule fields =
        noFields()
            .that()
            .areDeclaredInClassesThat()
            .resideInAnyPackage(EXACT_ARITHMETIC)
            .should()
            .haveRawType(FLOATING_POINT_TYPE)
            .allowEmptyShould(true);
    ArchRule signatures =
        noCodeUnits()
            .that()
            .areDeclaredInClassesThat()
            .resideInAnyPackage(EXACT_ARITHMETIC)
            .should()
            .haveRawReturnType(FLOATING_POINT_TYPE)
            .orShould()
            .haveRawParameterTypes(anyElementThat(FLOATING_POINT_TYPE))
            .allowEmptyShould(true);
    ArchRule calls =
        noClasses()
            .that()
            .resideInAnyPackage(EXACT_ARITHMETIC)
            .should()
            .accessTargetWhere(USES_FLOATING_POINT)
            .allowEmptyShould(true);
    return CompositeArchRule.of(fields).and(signatures).and(calls);
  }
}
