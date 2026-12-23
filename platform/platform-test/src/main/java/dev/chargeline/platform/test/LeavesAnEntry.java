package dev.chargeline.platform.test;

import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaEnumConstant;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;

final class LeavesAnEntry extends ArchCondition<JavaMethod> {

  private static final String MAPPINGS = "org.springframework.web.bind.annotation.";
  private static final String OUR_CODE = "dev.chargeline.";
  private static final String AUDIT = OUR_CODE + "platform.messaging.Audit";
  private static final Set<String> WRITES =
      Set.of("PostMapping", "PutMapping", "PatchMapping", "DeleteMapping");
  private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

  private final Set<String> exceptions;

  LeavesAnEntry(Set<String> exceptions) {
    super("leave an entry in the audit trail when they write");
    this.exceptions = exceptions;
  }

  @Override
  public void check(JavaMethod endpoint, ConditionEvents events) {
    String name = endpoint.getOwner().getName() + "." + endpoint.getName();
    if (writes(endpoint) && !exceptions.contains(name) && !reachesTheAudit(endpoint)) {
      events.add(SimpleConditionEvent.violated(endpoint, name + " writes and leaves no entry"));
    }
  }

  private static boolean writes(JavaMethod endpoint) {
    return Stream.concat(
            Stream.of(endpoint),
            endpoint.getOwner().getAllRawInterfaces().stream()
                .flatMap(contract -> sameMethod(contract, endpoint)))
        .flatMap(method -> method.getAnnotations().stream())
        .anyMatch(LeavesAnEntry::isForWrites);
  }

  private static boolean isForWrites(JavaAnnotation<?> annotation) {
    JavaClass type = annotation.getRawType();
    if (!type.getName().startsWith(MAPPINGS)) {
      return type.getName().startsWith(OUR_CODE)
          && type.getAnnotations().stream().anyMatch(LeavesAnEntry::isForWrites);
    }
    if (!"RequestMapping".equals(type.getSimpleName())) {
      return WRITES.contains(type.getSimpleName());
    }
    Object[] verbs = (Object[]) annotation.get("method").orElseGet(() -> new Object[0]);
    return verbs.length == 0
        || Arrays.stream(verbs).anyMatch(verb -> !READS.contains(((JavaEnumConstant) verb).name()));
  }

  private static boolean reachesTheAudit(JavaMethod endpoint) {
    Set<JavaCodeUnit> seen = new HashSet<>(Set.of(endpoint));
    Deque<JavaCodeUnit> open = new ArrayDeque<>(seen);
    while (!open.isEmpty()) {
      JavaCodeUnit unit = open.pop();
      if (AUDIT.equals(unit.getOwner().getName()) && unit.getName().startsWith("record")) {
        return true;
      }
      Stream.concat(unit.getCallsFromSelf().stream(), unit.getCodeUnitReferencesFromSelf().stream())
          .flatMap(LeavesAnEntry::targets)
          .filter(seen::add)
          .forEach(open::push);
    }
    return false;
  }

  private static Stream<JavaCodeUnit> targets(JavaCodeUnitAccess<?> access) {
    return access.getTarget().resolveMember().stream()
        .flatMap(
            target ->
                Stream.concat(
                    Stream.of(target),
                    target instanceof JavaMethod method
                            && method.getOwner().getName().startsWith(OUR_CODE)
                        ? method.getOwner().getAllSubclasses().stream()
                            .flatMap(type -> sameMethod(type, method))
                        : Stream.of()));
  }

  private static Stream<JavaMethod> sameMethod(JavaClass type, JavaMethod method) {
    return type
        .tryGetMethod(
            method.getName(),
            method.getRawParameterTypes().stream().map(JavaClass::getName).toArray(String[]::new))
        .stream();
  }
}
