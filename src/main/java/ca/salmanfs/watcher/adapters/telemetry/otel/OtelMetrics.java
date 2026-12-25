package ca.salmanfs.watcher.adapters.telemetry.otel;

import ca.salmanfs.watcher.application.port.Metrics;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleGauge;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import io.opentelemetry.sdk.metrics.export.PeriodicMetricReader;
import io.opentelemetry.sdk.resources.Resource;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * OpenTelemetry implementation of the {@link Metrics} port (ADR 0009).
 *
 * <p>Every run gets its own meter provider, exported exactly once when the run ends. Counters
 * therefore start at zero in each run and arrive as one sample per run, in {@code once} and in
 * {@code scheduled} mode alike, so {@code sum_over_time} over any range is an exact total.
 */
public final class OtelMetrics implements Metrics, AutoCloseable {

  private static final AttributeKey<String> SOURCE = AttributeKey.stringKey("source");
  private static final AttributeKey<String> CHANGE = AttributeKey.stringKey("change");
  private static final AttributeKey<String> SINK = AttributeKey.stringKey("sink");
  private static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("outcome");
  private static final AttributeKey<String> STATUS = AttributeKey.stringKey("status");

  /** Seconds. A fetch is usually sub-second; retries with backoff can push it past a minute. */
  private static final List<Double> FETCH_BUCKETS =
      List.of(0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 30.0, 60.0, 120.0);

  private final Resource resource;
  private final Supplier<MetricExporter> exporters;
  private Instruments current;

  public OtelMetrics(String serviceName, String otlpEndpoint) {
    this(
        serviceName,
        () ->
            OtlpHttpMetricExporter.builder()
                .setEndpoint(metricsEndpoint(otlpEndpoint))
                .setTimeout(Duration.ofSeconds(10))
                .build());
  }

  /** Visible for tests. An exporter is created per run, because export ends with its shutdown. */
  OtelMetrics(String serviceName, Supplier<MetricExporter> exporters) {
    this.resource =
        Resource.getDefault()
            .merge(
                Resource.create(
                    Attributes.of(AttributeKey.stringKey("service.name"), serviceName)));
    this.exporters = exporters;
  }

  /** Accepts the same values as the traces endpoint: a base OTLP endpoint or a full one. */
  static String metricsEndpoint(String endpoint) {
    String base = endpoint.strip().replaceAll("/+$", "").replaceAll("/v1/(traces|metrics)$", "");
    return base + "/v1/metrics";
  }

  @Override
  public synchronized void targetSucceeded(String source, int created, int updated, int closed) {
    LongCounter postings = instruments().postings();
    postings.add(created, Attributes.of(SOURCE, source, CHANGE, "created"));
    postings.add(updated, Attributes.of(SOURCE, source, CHANGE, "updated"));
    postings.add(closed, Attributes.of(SOURCE, source, CHANGE, "closed"));
    instruments().targetFailures().add(0, Attributes.of(SOURCE, source));
  }

  @Override
  public synchronized void targetFailed(String source) {
    instruments().targetFailures().add(1, Attributes.of(SOURCE, source));
  }

  @Override
  public synchronized void fetched(String source, boolean success, Duration duration) {
    instruments()
        .fetchDuration()
        .record(
            seconds(duration),
            Attributes.of(SOURCE, source, OUTCOME, success ? "success" : "failure"));
  }

  @Override
  public synchronized void dispatched(
      String sink, int delivered, int failed, int retrying, int suppressed) {
    LongCounter outbox = instruments().outboxEvents();
    outbox.add(delivered, Attributes.of(SINK, sink, OUTCOME, "delivered"));
    outbox.add(failed, Attributes.of(SINK, sink, OUTCOME, "failed"));
    outbox.add(retrying, Attributes.of(SINK, sink, OUTCOME, "retrying"));
    outbox.add(suppressed, Attributes.of(SINK, sink, OUTCOME, "suppressed"));
  }

  @Override
  public synchronized void runFinished(String status, Duration duration) {
    instruments().runDuration().set(seconds(duration), Attributes.of(STATUS, status));
    export();
  }

  /** Exports what a run that never finished had recorded. Called when the context closes. */
  @Override
  public synchronized void close() {
    export();
  }

  private void export() {
    if (current != null) {
      // Shutdown collects and exports once; a flush before it would send every sample twice.
      current.provider().shutdown().join(10, TimeUnit.SECONDS);
      current = null;
    }
  }

  private Instruments instruments() {
    if (current == null) {
      current = Instruments.create(resource, exporters.get());
    }
    return current;
  }

  private static double seconds(Duration duration) {
    return duration.toNanos() / 1e9;
  }

  private record Instruments(
      SdkMeterProvider provider,
      LongCounter postings,
      LongCounter targetFailures,
      LongCounter outboxEvents,
      DoubleHistogram fetchDuration,
      DoubleGauge runDuration) {

    static Instruments create(Resource resource, MetricExporter exporter) {
      SdkMeterProvider provider =
          SdkMeterProvider.builder()
              .setResource(resource)
              // Never fires on its own: the export happens when the run ends.
              .registerMetricReader(
                  PeriodicMetricReader.builder(exporter).setInterval(Duration.ofDays(365)).build())
              .build();
      Meter meter = provider.get("ca.salmanfs.watcher");
      return new Instruments(
          provider,
          meter
              .counterBuilder("watcher.postings")
              .setUnit("{posting}")
              .setDescription("Posting changes detected")
              .build(),
          meter
              .counterBuilder("watcher.target.failures")
              .setUnit("{target}")
              .setDescription("Boards that failed for a run")
              .build(),
          meter
              .counterBuilder("watcher.outbox.events")
              .setUnit("{event}")
              .setDescription("Outbox delivery outcomes")
              .build(),
          meter
              .histogramBuilder("watcher.fetch.duration")
              .setUnit("s")
              .setDescription("Time to fetch one board, including retries and rate-limit waits")
              .setExplicitBucketBoundariesAdvice(FETCH_BUCKETS)
              .build(),
          meter
              .gaugeBuilder("watcher.run.duration")
              .setUnit("s")
              .setDescription("Duration of a run")
              .build());
    }
  }
}
