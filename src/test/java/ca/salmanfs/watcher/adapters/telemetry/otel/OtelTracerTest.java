package ca.salmanfs.watcher.adapters.telemetry.otel;

import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.application.port.Tracer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OtelTracerTest {

  @Test
  void spansNestLinkAndFlushOnClose() {
    InMemorySpanExporter exporter = InMemorySpanExporter.create();
    OtelTracer tracer = new OtelTracer("job-posting-watcher", exporter);
    String originTraceparent;
    try (Tracer.Span run = tracer.start("watcher.run", Map.of("run.mode", "once"), List.of())) {
      originTraceparent = run.traceparent();
      assertThat(tracer.currentTraceparent()).isEqualTo(originTraceparent);
      try (Tracer.Span target =
          tracer.start("watcher.target", Map.of("board.token", "acme"), List.of())) {
        target.attribute("fetch.posting_count", 3L);
        target.event("posting.change", Map.of("posting.key", "greenhouse:acme:1"));
      }
    }
    // A later dispatch batch links back to the originating run's trace.
    try (Tracer.Span dispatch =
        tracer.start("watcher.dispatch", Map.of("sink", "assistant"), List.of(originTraceparent))) {
      assertThat(dispatch.traceparent()).startsWith("00-");
    }
    // Snapshot before close: exporter shutdown clears its buffer. close() itself must not throw
    // and is what flushes the batch processor in production.
    List<SpanData> spans = exporter.getFinishedSpanItems();
    tracer.close();
    assertThat(spans)
        .extracting(SpanData::getName)
        .containsExactlyInAnyOrder("watcher.run", "watcher.target", "watcher.dispatch");
    SpanData run =
        spans.stream().filter(s -> s.getName().equals("watcher.run")).findFirst().orElseThrow();
    SpanData target =
        spans.stream().filter(s -> s.getName().equals("watcher.target")).findFirst().orElseThrow();
    SpanData dispatch =
        spans.stream()
            .filter(s -> s.getName().equals("watcher.dispatch"))
            .findFirst()
            .orElseThrow();
    assertThat(target.getParentSpanId()).isEqualTo(run.getSpanId());
    assertThat(target.getEvents()).hasSize(1);
    assertThat(dispatch.getLinks()).hasSize(1);
    assertThat(dispatch.getLinks().get(0).getSpanContext().getTraceId())
        .isEqualTo(run.getTraceId());
  }

  @Test
  void tracesEndpointAcceptsBaseOrFullUrl() {
    assertThat(OtelTracer.tracesEndpoint("http://localhost:4318"))
        .isEqualTo("http://localhost:4318/v1/traces");
    assertThat(OtelTracer.tracesEndpoint("http://localhost:4318/v1/traces"))
        .isEqualTo("http://localhost:4318/v1/traces");
  }
}
