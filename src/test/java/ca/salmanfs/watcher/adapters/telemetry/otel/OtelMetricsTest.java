package ca.salmanfs.watcher.adapters.telemetry.otel;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.metrics.InstrumentType;
import io.opentelemetry.sdk.metrics.data.AggregationTemporality;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.MetricExporter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class OtelMetricsTest {

  /** Every export call, in order. */
  private final List<Collection<MetricData>> exports = new ArrayList<>();

  private final OtelMetrics metrics =
      new OtelMetrics(
          "job-posting-watcher",
          () ->
              new MetricExporter() {
                @Override
                public AggregationTemporality getAggregationTemporality(InstrumentType type) {
                  return AggregationTemporality.CUMULATIVE;
                }

                @Override
                public CompletableResultCode export(Collection<MetricData> data) {
                  exports.add(List.copyOf(data));
                  return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode flush() {
                  return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode shutdown() {
                  return CompletableResultCode.ofSuccess();
                }
              });

  private Map<String, Long> counter(int export, String name) {
    return exports.get(export).stream()
        .filter(metric -> metric.getName().equals(name))
        .flatMap(metric -> metric.getLongSumData().getPoints().stream())
        .collect(
            Collectors.toMap(
                point ->
                    point.getAttributes().asMap().values().stream()
                        .map(Object::toString)
                        .sorted()
                        .collect(Collectors.joining(" ")),
                point -> point.getValue()));
  }

  @Test
  void eachRunIsExportedOnceAndStartsFromZero() {
    metrics.targetSucceeded("lever", 3, 1, 0);
    metrics.targetSucceeded("lever", 2, 0, 0);
    metrics.targetFailed("ashby");
    metrics.fetched("lever", "success", Duration.ofMillis(300));
    metrics.dispatched("email", 4, 0, 1, 0);
    metrics.runFinished("partial", Duration.ofSeconds(2));

    metrics.targetSucceeded("lever", 1, 0, 0);
    metrics.runFinished("succeeded", Duration.ofSeconds(1));
    metrics.close();

    assertThat(exports).as("one export per run, none from close()").hasSize(2);
    assertThat(counter(0, "watcher.postings"))
        .containsOnly(
            Map.entry("created lever", 5L),
            Map.entry("lever updated", 1L),
            Map.entry("closed lever", 0L));
    assertThat(counter(0, "watcher.target.failures"))
        .containsOnly(Map.entry("ashby", 1L), Map.entry("lever", 0L));
    assertThat(counter(0, "watcher.outbox.events"))
        .containsEntry("delivered email", 4L)
        .containsEntry("email retrying", 1L);
    assertThat(exports.get(0))
        .extracting(MetricData::getName)
        .contains("watcher.fetch.duration", "watcher.run.duration");
    assertThat(counter(1, "watcher.postings")).containsEntry("created lever", 1L);
  }

  @Test
  void closeExportsARunThatNeverFinished() {
    metrics.targetFailed("ashby");

    metrics.close();

    assertThat(exports).hasSize(1);
  }

  @Test
  void metricsEndpointAcceptsTheSameValuesAsTraces() {
    assertThat(List.of("http://c:4318", "http://c:4318/", "http://c:4318/v1/traces"))
        .allSatisfy(endpoint ->
            assertThat(OtelMetrics.metricsEndpoint(endpoint))
                .isEqualTo("http://c:4318/v1/metrics"));
  }
}
