package dev.chargeline.platform.messaging;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

final class Traces {

  static final String HEADER = "traceparent";

  private record Work(String parent, String target) {}

  private record Sending(Span span, String header) {}

  private final Tracer tracer;
  private final Propagator propagator;

  Traces(Tracer tracer, Propagator propagator) {
    this.tracer = tracer;
    this.propagator = propagator;
  }

  String current() {
    Span span = tracer.currentSpan();
    return span == null ? null : header(span);
  }

  Set<Long> sending(
      String system, List<Broker.Row> rows, Function<List<Broker.Row>, Set<Long>> send) {
    Map<Work, Long> sizes = new HashMap<>();
    Map<Work, Sending> open = new HashMap<>();
    List<Broker.Row> traced = new ArrayList<>(rows.size());
    for (Broker.Row row : rows) {
      if (row.traceparent() == null) {
        traced.add(row);
      } else {
        Work work = new Work(row.traceparent(), row.target());
        sizes.merge(work, 1L, Long::sum);
        Sending sending =
            open.computeIfAbsent(work, first -> begin(Span.Kind.PRODUCER, "publish", system, work));
        traced.add(row.tracedAs(sending.header()));
      }
    }
    Set<Long> sent = send.apply(traced);
    rows.stream()
        .filter(row -> row.traceparent() != null && sent.contains(row.id()))
        .map(row -> new Work(row.traceparent(), row.target()))
        .distinct()
        .forEach(
            work ->
                open.get(work).span().tag("messaging.batch.message_count", sizes.get(work)).end());
    return sent;
  }

  void handling(
      String system,
      String target,
      String consumer,
      List<String> parents,
      Runnable handle,
      Consumer<RuntimeException> failed) {
    Set<String> distinct = new HashSet<>(parents);
    List<Span> spans =
        distinct.stream()
            .filter(Objects::nonNull)
            .map(parent -> begin(Span.Kind.CONSUMER, "process", system, new Work(parent, target)))
            .map(started -> started.span().tag("messaging.consumer.group.name", consumer))
            .toList();
    Span shared = distinct.size() == 1 && spans.size() == 1 ? spans.getFirst() : null;
    Tracer.SpanInScope scope = tracer.withSpan(shared);
    try {
      handle.run();
    } catch (RuntimeException failure) {
      if (!(failure instanceof NotYet)) {
        spans.forEach(span -> span.error(failure));
      }
      failed.accept(failure);
    } finally {
      scope.close();
      spans.forEach(Span::end);
    }
  }

  private Sending begin(Span.Kind kind, String operation, String system, Work work) {
    Span span =
        propagator
            .extract(work.parent(), (parent, name) -> HEADER.equals(name) ? parent : null)
            .kind(kind)
            .name(operation + " " + work.target())
            .tag("messaging.system", system)
            .tag("messaging.destination.name", work.target())
            .start();
    return new Sending(span, header(span));
  }

  private String header(Span span) {
    Map<String, String> headers = new HashMap<>();
    propagator.inject(span.context(), headers, Map::put);
    return headers.get(HEADER);
  }
}
