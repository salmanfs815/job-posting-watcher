package ca.salmanfs.watcher.adapters.telemetry.otel;

import ca.salmanfs.watcher.application.port.Tracer;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import io.opentelemetry.context.propagation.TextMapSetter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanLimits;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * OpenTelemetry implementation of the {@link Tracer} port (ADR 0008).
 *
 * <p>Export is OTLP/HTTP and off unless an endpoint is configured ({@code
 * OTEL_EXPORTER_OTLP_ENDPOINT} or {@code watcher.telemetry.otlp-endpoint}); with no endpoint spans
 * are still created so traceparents propagate, they just go nowhere. {@link #close()} flushes and
 * shuts the SDK down — essential for a short-lived job, whose last spans would otherwise be lost
 * when the process exits.
 */
public final class OtelTracer implements Tracer, AutoCloseable {

  private static final TextMapPropagator PROPAGATOR =
      io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator.getInstance();
  private static final TextMapGetter<Map<String, String>> GETTER =
      new TextMapGetter<>() {
        public Iterable<String> keys(Map<String, String> carrier) {
          return carrier.keySet();
        }

        public String get(Map<String, String> carrier, String key) {
          return carrier == null ? null : carrier.get(key);
        }
      };
  private static final TextMapSetter<Map<String, String>> SETTER = Map::put;

  private final OpenTelemetrySdk sdk;
  private final io.opentelemetry.api.trace.Tracer tracer;

  public OtelTracer(String serviceName, String otlpEndpoint) {
    this(
        serviceName,
        otlpEndpoint == null || otlpEndpoint.isBlank()
            ? null
            : OtlpHttpSpanExporter.builder()
                .setEndpoint(tracesEndpoint(otlpEndpoint))
                .setTimeout(Duration.ofSeconds(10))
                .build(),
        true);
  }

  /** Visible for tests: inject an in-memory exporter (simple processor, no batching delay). */
  OtelTracer(String serviceName, SpanExporter exporter) {
    this(serviceName, exporter, false);
  }

  private OtelTracer(String serviceName, SpanExporter exporter, boolean batch) {
    io.opentelemetry.sdk.trace.SdkTracerProviderBuilder provider =
        SdkTracerProvider.builder()
            .setResource(
                Resource.getDefault()
                    .merge(
                        Resource.create(
                            Attributes.of(
                                io.opentelemetry.api.common.AttributeKey.stringKey("service.name"),
                                serviceName))))
            .setSpanLimits(
                SpanLimits.builder().setMaxNumberOfLinks(128).setMaxNumberOfEvents(512).build());
    if (exporter != null) {
      provider.addSpanProcessor(
          batch
              ? BatchSpanProcessor.builder(exporter)
                  .setScheduleDelay(Duration.ofSeconds(1))
                  .setExporterTimeout(Duration.ofSeconds(10))
                  .build()
              : io.opentelemetry.sdk.trace.export.SimpleSpanProcessor.create(exporter));
    }
    this.sdk = OpenTelemetrySdk.builder().setTracerProvider(provider.build()).build();
    this.tracer = sdk.getTracer("ca.salmanfs.watcher");
  }

  /** Accepts a base OTLP endpoint or a full traces endpoint. */
  static String tracesEndpoint(String endpoint) {
    String trimmed = endpoint.strip().replaceAll("/+$", "");
    return trimmed.endsWith("/v1/traces") ? trimmed : trimmed + "/v1/traces";
  }

  @Override
  public Span start(String name, Map<String, String> attributes, List<String> links) {
    io.opentelemetry.api.trace.SpanBuilder builder =
        tracer.spanBuilder(name).setSpanKind(SpanKind.INTERNAL);
    attributes.forEach(builder::setAttribute);
    for (String link : links) {
      SpanContext linked = parseTraceparent(link);
      if (linked != null && linked.isValid()) {
        builder.addLink(linked);
      }
    }
    io.opentelemetry.api.trace.Span span = builder.startSpan();
    Scope scope = span.makeCurrent();
    return new OtelSpan(span, scope);
  }

  @Override
  public String currentTraceparent() {
    SpanContext context = io.opentelemetry.api.trace.Span.current().getSpanContext();
    return context.isValid() ? traceparent(context) : null;
  }

  static String traceparent(SpanContext context) {
    return "00-"
        + context.getTraceId()
        + "-"
        + context.getSpanId()
        + "-"
        + (context.isSampled() ? "01" : "00");
  }

  static SpanContext parseTraceparent(String traceparent) {
    if (traceparent == null || traceparent.isBlank()) {
      return null;
    }
    Context extracted =
        PROPAGATOR.extract(Context.root(), Map.of("traceparent", traceparent.strip()), GETTER);
    SpanContext context = io.opentelemetry.api.trace.Span.fromContext(extracted).getSpanContext();
    if (!context.isValid()) {
      return null;
    }
    return SpanContext.createFromRemoteParent(
        context.getTraceId(),
        context.getSpanId(),
        TraceFlags.getSampled(),
        TraceState.getDefault());
  }

  /** Flushes pending spans and shuts down. Called when the Spring context closes, before exit. */
  @Override
  public void close() {
    sdk.getSdkTracerProvider().forceFlush().join(10, TimeUnit.SECONDS);
    sdk.getSdkTracerProvider().shutdown().join(10, TimeUnit.SECONDS);
  }

  private record OtelSpan(io.opentelemetry.api.trace.Span span, Scope scope)
      implements Tracer.Span {
    public void attribute(String key, String value) {
      if (value != null) {
        span.setAttribute(key, value);
      }
    }

    public void attribute(String key, long value) {
      span.setAttribute(key, value);
    }

    public void attribute(String key, boolean value) {
      span.setAttribute(key, value);
    }

    public void event(String name, Map<String, String> attributes) {
      AttributesBuilder builder = Attributes.builder();
      attributes.forEach((key, value) -> {
        if (value != null) {
          builder.put(key, value);
        }
      });
      span.addEvent(name, builder.build());
    }

    public void error(Throwable error) {
      span.recordException(error);
      span.setStatus(StatusCode.ERROR, String.valueOf(error.getMessage()));
    }

    public String traceparent() {
      return OtelTracer.traceparent(span.getSpanContext());
    }

    public String traceId() {
      return span.getSpanContext().getTraceId();
    }

    public String spanId() {
      return span.getSpanContext().getSpanId();
    }

    public void close() {
      scope.close();
      span.end();
    }
  }
}
