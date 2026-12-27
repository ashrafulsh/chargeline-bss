package dev.chargeline.platform.telemetry;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.sdk.trace.data.DelegatingSpanData;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import java.util.List;
import java.util.Set;

final class SafeSpan extends DelegatingSpanData {

  private static final AttributeKey<String> CLASS = AttributeKey.stringKey("exception.type");
  private static final Set<String> KEPT =
      Set.of(
          "charging.groups",
          "charging.session",
          "client.name",
          "error",
          "exception",
          "jdbc.row-affected",
          "messaging.batch.message_count",
          "messaging.consumer.group.name",
          "messaging.destination.name",
          "messaging.system",
          "method",
          "outcome",
          "status",
          "uri");

  private final String name;
  private final Attributes attributes;
  private final List<EventData> events;
  private final List<LinkData> links;

  SafeSpan(SpanData span) {
    super(span);
    name = Masking.mask(span.getName());
    attributes = kept(span.getAttributes());
    events =
        span.getEvents().stream()
            .filter(event -> event.getAttributes().get(CLASS) != null)
            .map(SafeSpan::classOnly)
            .toList();
    links =
        span.getLinks().stream()
            .map(link -> LinkData.create(withoutState(link.getSpanContext())))
            .toList();
  }

  @Override
  public String getName() {
    return name;
  }

  @Override
  public Attributes getAttributes() {
    return attributes;
  }

  @Override
  public List<EventData> getEvents() {
    return events;
  }

  @Override
  public List<LinkData> getLinks() {
    return links;
  }

  @Override
  public StatusData getStatus() {
    return StatusData.create(super.getStatus().getStatusCode(), "");
  }

  @Override
  public SpanContext getSpanContext() {
    return withoutState(super.getSpanContext());
  }

  @Override
  public SpanContext getParentSpanContext() {
    return withoutState(super.getParentSpanContext());
  }

  private static EventData classOnly(EventData event) {
    return EventData.create(
        event.getEpochNanos(), "exception", Attributes.of(CLASS, event.getAttributes().get(CLASS)));
  }

  private static Attributes kept(Attributes all) {
    AttributesBuilder kept = Attributes.builder();
    all.forEach(
        (key, value) -> {
          if (KEPT.contains(key.getKey()) || key.getKey().startsWith("jdbc.query[")) {
            kept.put(key.getKey(), Masking.mask(String.valueOf(value)));
          }
        });
    return kept.build();
  }

  private static SpanContext withoutState(SpanContext context) {
    if (context.getTraceState().isEmpty()) {
      return context;
    }
    return context.isRemote()
        ? SpanContext.createFromRemoteParent(
            context.getTraceId(),
            context.getSpanId(),
            context.getTraceFlags(),
            TraceState.getDefault())
        : SpanContext.create(
            context.getTraceId(),
            context.getSpanId(),
            context.getTraceFlags(),
            TraceState.getDefault());
  }
}
