package dev.chargeline.commerce.application;

import dev.chargeline.commerce.application.FalloutTable.Filter;
import dev.chargeline.commerce.application.FalloutTable.Solution;
import dev.chargeline.commerce.application.OrderRefused.Reason;
import dev.chargeline.commerce.application.Subscriptions.Person;
import dev.chargeline.commerce.domain.Barred;
import dev.chargeline.commerce.domain.FalloutCode;
import dev.chargeline.commerce.domain.FalloutState;
import dev.chargeline.commerce.domain.Fault;
import dev.chargeline.commerce.domain.Fulfilment;
import dev.chargeline.commerce.domain.Repair;
import dev.chargeline.commerce.domain.Talk;
import dev.chargeline.commerce.domain.TaskKind;
import dev.chargeline.commerce.domain.TaskWork;
import dev.chargeline.platform.messaging.Audit;
import dev.chargeline.platform.messaging.Change;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class FalloutCases {

  private static final Logger LOG = LoggerFactory.getLogger(FalloutCases.class);

  public record Wish(Repair repair, String reason, String reference, UUID number, UUID sim) {}

  public record CaseView(CaseRow row, Set<Repair> repairs, List<TaskWork.Try> tries) {}

  public record Bulk(int again, List<UUID> left) {}

  private final FalloutTable table;
  private final FulfilmentTable work;
  private final TaskFlow flow;
  private final Stock stock;
  private final SubscriptionTable lines;
  private final OrderEngine engine;
  private final TransactionTemplate transaction;
  private final TransactionTemplate alone;
  private final Audit audit;
  private final Clock clock;

  FalloutCases(
      FalloutTable table,
      FulfilmentTable work,
      TaskFlow flow,
      Stock stock,
      SubscriptionTable lines,
      OrderEngine engine,
      TransactionTemplate transaction,
      Audit audit,
      Clock clock) {
    this.table = table;
    this.work = work;
    this.flow = flow;
    this.stock = stock;
    this.lines = lines;
    this.engine = engine;
    this.transaction = transaction;
    this.alone = new TransactionTemplate(transaction.getTransactionManager());
    this.alone.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.audit = audit;
    this.clock = clock;
  }

  public List<CaseRow> page(
      FalloutState state, FalloutCode code, String assignee, UUID after, int size) {
    return transaction.execute(
        status -> table.page(new Filter(state, code, assignee), after, size));
  }

  public CaseView one(UUID id) {
    return transaction.execute(status -> view(caseOf(id)));
  }

  public CaseView assign(UUID id, Person person) {
    return transaction.execute(
        status -> {
          CaseRow before = caseOf(id);
          if (!table.assign(id, person.id())) {
            throw new OrderRefused(Reason.CASE_CLOSED);
          }
          CaseRow after = caseOf(id);
          audit.record(change("fallout.assign", before, after));
          return view(after);
        });
  }

  public CaseView repair(UUID id, Wish wish, Person person) {
    CaseView repaired = transaction.execute(status -> view(repaired(id, wish, person)));
    engine.run(repaired.row().orderId());
    return repaired;
  }

  public Bulk retry(Set<UUID> ids, Person person) {
    Wish again = new Wish(Repair.RETRY, "Tried again with others.", null, null, null);
    List<UUID> left = new ArrayList<>();
    for (UUID id : ids) {
      try {
        alone.executeWithoutResult(status -> repaired(id, again, person));
      } catch (OrderRefused refused) {
        left.add(id);
      } catch (RuntimeException failed) {
        LOG.warn("Case {} was not tried again", id, failed);
        left.add(id);
      }
    }
    return new Bulk(ids.size() - left.size(), List.copyOf(left));
  }

  private CaseRow repaired(UUID id, Wish wish, Person person) {
    OrderWork order = flow.open(caseOf(id).orderId()).orElseThrow();
    CaseRow found = caseOf(id);
    if (!found.isOpen()) {
      throw new OrderRefused(Reason.CASE_CLOSED);
    }
    TaskWork task = order.task(found.taskId());
    requireAllowed(order, found, task, wish.repair());
    refuseIncomplete(wish);
    Solution solution = new Solution(wish.repair(), wish.reason(), wish.reference());
    if (wish.repair() != Repair.ROLL_BACK) {
      flow.closeCases(order, List.of(task.id()), solution);
    }
    switch (wish.repair()) {
      case RETRY -> again(order, task, found);
      case CHANGE_NUMBER -> {
        LineRow line = lineOf(order, task);
        stock.exchangeNumber(line.resources().numberId(), wish.number(), person.id(), order.now());
        work.changeNumber(task.item(), line.line().id(), wish.number());
        again(order, task, found);
      }
      case CHANGE_SIM -> {
        LineRow line = lineOf(order, task);
        stock.exchangeCard(line.resources().simId(), wish.sim(), person.id(), order.now());
        work.changeSim(task.item(), line.line().id(), wish.sim());
        again(order, task, found);
      }
      case MARK_DONE -> markDone(order, task, found);
      case ROLL_BACK -> {
        order.isTakenBackBy(person);
        flow.undo(order, Fulfilment.covered(task.item(), order.plan()), solution);
      }
    }
    flow.save(order);
    CaseRow after = caseOf(id);
    audit.record(change("fallout.repair", found, after).because(wish.reason()));
    return after;
  }

  private LineRow lineOf(OrderWork order, TaskWork task) {
    return lines.line(order.line(task.item()), clock.instant()).orElseThrow();
  }

  private void again(OrderWork order, TaskWork task, CaseRow found) {
    if (found.code() == FalloutCode.LINE_BUSY) {
      order.put(task.waitingUntil(order.now().minus(OrderEngine.PATIENCE)));
      return;
    }
    if (found.compensation()) {
      TaskWork again = task.fresh().withANewNumber(true).talkIs(true, Talk.State.OPEN);
      order.put(again);
      flow.enqueue(order, again, true);
      return;
    }
    if (!task.kind().isAskedElsewhere()) {
      order.put(task.fresh().ready());
      return;
    }
    if (task.kind() == TaskKind.COLLECT_PREPAID) {
      TaskWork again = task.fresh().started(task.startedAt());
      order.put(again);
      flow.enqueue(order, again, false);
      return;
    }
    TaskWork fresh = task.fresh();
    TaskWork again =
        (task.isRefused() ? fresh.withANewNumber(false) : fresh.talkIs(false, Talk.State.ASKED))
            .started(task.startedAt());
    order.put(again);
    flow.enqueue(order, again, false);
  }

  private void markDone(OrderWork order, TaskWork task, CaseRow found) {
    if (found.compensation()) {
      order.put(task.talkIs(true, Talk.State.DONE));
      flow.settleUndone(order);
      return;
    }
    UUID line = order.line(task.item());
    Barred wanted = lineOf(order, task).line().wantedInTheNetwork();
    work.confirm(line, work.heard(line).sentSeq(), wanted);
    flow.finish(order, task.fresh(), "Marked done by a person.");
  }

  private static void requireAllowed(OrderWork order, CaseRow found, TaskWork task, Repair repair) {
    if (repair == Repair.ROLL_BACK && !found.compensation()) {
      if (order.isAStateOrder()) {
        throw new OrderRefused(Reason.STATE_ORDER);
      }
      if (order.isPastTheReturn(task.item())) {
        throw new OrderRefused(Reason.PAST_THE_RETURN);
      }
    }
    if (!allowed(found, order.isPastTheReturn(task.item())).contains(repair)) {
      throw new OrderRefused(Reason.REPAIR_NOT_ALLOWED);
    }
  }

  private static Set<Repair> allowed(CaseRow found, boolean pastTheReturn) {
    return found.code().repairs(found.task(), found.compensation()).stream()
        .filter(repair -> repair != Repair.ROLL_BACK || !pastTheReturn)
        .filter(repair -> repair != Repair.CHANGE_NUMBER || found.hasANumber())
        .collect(Collectors.toUnmodifiableSet());
  }

  private static void refuseIncomplete(Wish wish) {
    List<Fault> faults = new ArrayList<>();
    if (wish.repair() == Repair.MARK_DONE && isBlank(wish.reference())) {
      faults.add(new Fault("reference.missing", "/reference", "Name what proves that it is done."));
    }
    if (wish.repair() == Repair.CHANGE_NUMBER && wish.number() == null) {
      faults.add(new Fault("number.missing", "/msisdnId", "Choose the new number."));
    }
    if (wish.repair() == Repair.CHANGE_SIM && wish.sim() == null) {
      faults.add(new Fault("sim.missing", "/simCardId", "Choose the new SIM card."));
    }
    if (!faults.isEmpty()) {
      throw OrderRefused.repair(faults);
    }
  }

  private static boolean isBlank(String text) {
    return text == null || text.isBlank();
  }

  private CaseRow caseOf(UUID id) {
    return table.one(id).orElseThrow(() -> new OrderRefused(Reason.CASE_UNKNOWN));
  }

  private CaseView view(CaseRow row) {
    if (!row.isOpen()) {
      return new CaseView(row, Set.of(), work.task(row.taskId()).tries());
    }
    List<TaskWork> tasks =
        work.tasks(row.orderId()).stream()
            .filter(task -> task.item().equals(row.itemId()))
            .toList();
    boolean past = Fulfilment.isPastTheReturn(tasks.stream().map(TaskWork::task).toList());
    return new CaseView(row, allowed(row, past), work.task(row.taskId()).tries());
  }

  private static Change change(String action, CaseRow before, CaseRow after) {
    return Change.of(action, "fallout-case", after.id().toString())
        .from(facts(before))
        .to(facts(after));
  }

  private static Map<String, Object> facts(CaseRow row) {
    Map<String, Object> facts = new HashMap<>();
    facts.put("order", row.orderNumber());
    facts.put("code", row.code().code());
    facts.put("state", row.state().name());
    facts.put("assignee", row.assignee());
    facts.put("repair", row.repair() == null ? null : row.repair().name());
    facts.put("reference", row.reference());
    facts.put("line", new Change.Secret(row.line()));
    return facts;
  }
}
