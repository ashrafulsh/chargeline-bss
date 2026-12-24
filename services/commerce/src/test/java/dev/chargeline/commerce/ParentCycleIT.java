package dev.chargeline.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class ParentCycleIT extends CustomerTest {

  @Test
  void nobodyIsAboveItself() {
    Answer top = customer(company("Top"));
    Answer middle = customer(withParent(company("Middle"), top.id()));
    Answer low = customer(withParent(company("Low"), middle.id()));

    assertThat(middle.body().at("/parent/name").asString()).isEqualTo("Top");
    assertThat(under(top, low).problem()).isEqualTo("customer.parent-cycle");
    assertThat(under(top, middle).status()).isEqualTo(409);
    assertThat(under(top, top).status()).isEqualTo(409);
  }

  @Test
  void thereAreThreeLevels() {
    Answer top = customer(company("Top"));
    Answer middle = customer(withParent(company("Middle"), top.id()));
    Answer low = customer(withParent(company("Low"), middle.id()));

    assertThat(
            agent(HttpMethod.POST, CUSTOMERS, null, withParent(company("Lowest"), low.id()))
                .faults())
        .containsExactly("parent.too-deep /parentId");
    Answer tree = customer(company("Another top"));
    customer(withParent(company("Another low"), tree.id()));
    assertThat(under(tree, middle).faults()).containsExactly("parent.too-deep /parentId");
    assertThat(under(tree, top).status()).isEqualTo(200);
  }

  @Test
  void onlyAnActiveOrganisationIsAParent() {
    Answer person = customer(person("Mira Thorne"));
    Answer gone = closed(customer(company("Gone")));

    assertThat(under(customer(company("One")), person).faults())
        .containsExactly("parent.not-possible /parentId");
    assertThat(under(customer(company("Two")), gone).faults())
        .containsExactly("parent.not-possible /parentId");
    assertThat(under(person, customer(company("Three"))).faults())
        .containsExactly("parent.not-possible /parentId");
    assertThat(
            agent(
                    HttpMethod.POST,
                    CUSTOMERS,
                    null,
                    withParent(company("Four"), UUID.randomUUID().toString()))
                .faults())
        .containsExactly("parent.unknown /parentId");
  }

  @Test
  void aCustomerUnderAClosedOrganisationCanStillBeChanged() {
    Answer top = customer(company("Top"));
    Answer low = customer(withParent(company("Low"), top.id()));
    closed(top);

    Answer named = changeCustomer(low, "{\"name\":\"Lower\",\"parentId\":\"" + top.id() + "\"}");

    assertThat(named.status()).isEqualTo(200);
    assertThat(named.body().at("/parent/id").asString()).isEqualTo(top.id());
  }

  @Test
  void aParentCanBeTakenAway() {
    Answer top = customer(company("Top"));
    Answer low = customer(withParent(company("Low"), top.id()));

    Answer free = changeCustomer(low, "{\"remove\":[\"PARENT\"]}");

    assertThat(free.status()).isEqualTo(200);
    assertThat(free.body().has("parent")).isFalse();
  }

  @RepeatedTest(10)
  void twoMovesThatTogetherMakeACircleDoNotBothHappen() throws InterruptedException {
    Answer one = customer(company("One"));
    Answer two = customer(company("Two"));

    List<Integer> answers =
        together(List.of(() -> under(one, two).status(), () -> under(two, one).status()));

    assertThat(answers).containsExactlyInAnyOrder(200, 409);
  }

  private Answer under(Answer child, Answer parent) {
    return changeCustomer(customer(child.id()), "{\"parentId\":\"" + parent.id() + "\"}");
  }

  static <T> List<T> together(List<Callable<T>> work) throws InterruptedException {
    try (ExecutorService people = Executors.newVirtualThreadPerTaskExecutor()) {
      return people.invokeAll(work).stream().map(done -> done.resultNow()).toList();
    }
  }
}
