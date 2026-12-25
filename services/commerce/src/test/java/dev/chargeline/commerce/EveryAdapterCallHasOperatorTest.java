package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import dev.chargeline.commerce.application.Charging;
import dev.chargeline.commerce.application.Network;
import dev.chargeline.platform.core.TenantContext;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EveryAdapterCallHasOperatorTest {

  private static final JavaClasses SERVICE =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("dev.chargeline.commerce");

  @ParameterizedTest
  @ValueSource(classes = {Network.class, Charging.class})
  void nobodyNamesTheOperatorOfACall(Class<?> port) {
    assertThat(SERVICE.get(port).getMethods())
        .isNotEmpty()
        .noneMatch(
            method ->
                method.getRawParameterTypes().stream()
                    .anyMatch(type -> type.isEquivalentTo(UUID.class)));
  }

  @ParameterizedTest
  @ValueSource(classes = {Network.class, Charging.class})
  void everyCallTakesItFromTheContext(Class<?> port) {
    List<JavaMethod> calls =
        SERVICE.stream()
            .filter(type -> !type.isInterface() && type.isAssignableTo(port))
            .map(JavaClass::getMethods)
            .flatMap(methods -> methods.stream())
            .filter(method -> method.getModifiers().contains(JavaModifier.PUBLIC))
            .filter(method -> !method.getModifiers().contains(JavaModifier.SYNTHETIC))
            .toList();

    assertThat(calls).hasSizeGreaterThanOrEqualTo(2);
    assertThat(calls)
        .allMatch(
            method ->
                method.getMethodCallsFromSelf().stream()
                    .anyMatch(
                        call ->
                            call.getTargetOwner().isEquivalentTo(TenantContext.class)
                                && call.getName().equals("require")));
  }
}
