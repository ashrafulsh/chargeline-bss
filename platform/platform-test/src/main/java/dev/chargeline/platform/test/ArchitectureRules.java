package dev.chargeline.platform.test;

import static com.tngtech.archunit.base.DescribedPredicate.anyElementThat;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noCodeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget.CodeUnitAccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.SignedInIsEnough;
import dev.chargeline.platform.core.TenantSource;
import java.util.List;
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

  private static final List<String> LISTENS =
      List.of(
          "org.springframework.kafka.annotation.KafkaListener",
          "org.springframework.kafka.annotation.KafkaListeners",
          "org.springframework.amqp.rabbit.annotation.RabbitListener",
          "org.springframework.amqp.rabbit.annotation.RabbitListeners",
          "org.springframework.scheduling.annotation.Scheduled",
          "org.springframework.scheduling.annotation.Schedules");
  private static final DescribedPredicate<JavaMethod> ARE_ENDPOINTS =
      DescribedPredicate.describe(
          "are handlers of requests",
          method ->
              (method.getOwner().isMetaAnnotatedWith("org.springframework.stereotype.Controller")
                      && method.getModifiers().contains(JavaModifier.PUBLIC)
                      && !method.getModifiers().contains(JavaModifier.SYNTHETIC))
                  || method.isMetaAnnotatedWith(
                          "org.springframework.web.bind.annotation.RequestMapping")
                      && !method.getOwner().isInterface());
  private static final DescribedPredicate<JavaMethod> ARE_ENTRIES =
      DescribedPredicate.describe(
              "are handlers of messages or schedules",
              (JavaMethod method) ->
                  LISTENS.stream().anyMatch(method::isMetaAnnotatedWith)
                      || LISTENS.stream().anyMatch(method::isAnnotatedWith))
          .or(ARE_ENDPOINTS);
  private static final DescribedPredicate<JavaMethod> ANSWER_A_PERSON =
      DescribedPredicate.describe(
          "answer a signed-in person",
          method ->
              method
                  .tryGetAnnotationOfType(TenantSource.class)
                  .or(() -> method.getOwner().tryGetAnnotationOfType(TenantSource.class))
                  .map(TenantSource::value)
                  .filter(Set.of(TenantSource.Kind.TOKEN, TenantSource.Kind.PLATFORM)::contains)
                  .isPresent());

  private static final String[] BROKERS = {
    "org.apache.kafka..",
    "org.springframework.kafka..",
    "org.springframework.amqp..",
    "com.rabbitmq.."
  };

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

  public static ArchRule onlyTheMessagingLibraryTalksToBrokers() {
    return noClasses()
        .that()
        .resideOutsideOfPackage("dev.chargeline.platform.messaging..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(BROKERS)
        .allowEmptyShould(true);
  }

  public static ArchRule everyEntryHasTenantSource() {
    return methods()
        .that(ARE_ENTRIES)
        .should()
        .beAnnotatedWith(TenantSource.class)
        .orShould()
        .beDeclaredInClassesThat()
        .areAnnotatedWith(TenantSource.class)
        .allowEmptyShould(true);
  }

  public static ArchRule everyEndpointIsGuarded() {
    return methods()
        .that(ARE_ENDPOINTS)
        .and(ANSWER_A_PERSON)
        .should()
        .beAnnotatedWith(RequiresPermission.class)
        .orShould()
        .beAnnotatedWith(SignedInIsEnough.class)
        .allowEmptyShould(true);
  }

  public static ArchRule everyWriteIsAudited(Set<String> exceptions) {
    return methods()
        .that(ARE_ENDPOINTS)
        .should(new LeavesAnEntry(exceptions))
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
