package ca.salmanfs.watcher.application.port;

import java.util.List;
import java.util.Map;

/**
 * Tracing port (brief §11). The application layer depends only on this interface; the OpenTelemetry
 * adapter implements it. Spans nest by thread context: a span started while another is open becomes
 * its child.
 */
public interface Tracer {

  /** Starts a span; closing it ends it. {@code links} are W3C traceparents of related traces. */
  Span start(String name, Map<String, String> attributes, List<String> links);

  default Span start(String name) {
    return start(name, Map.of(), List.of());
  }

  /** W3C {@code traceparent} of the span currently open on this thread, or {@code null}. */
  String currentTraceparent();

  interface Span extends AutoCloseable {
    void attribute(String key, String value);

    void attribute(String key, long value);

    void attribute(String key, boolean value);

    /** Per-posting changes and retries are span events, not spans, to keep volume small. */
    void event(String name, Map<String, String> attributes);

    void error(Throwable error);

    String traceparent();

    String traceId();

    String spanId();

    @Override
    void close();
  }

  /** No-op tracer for tests and for running with telemetry disabled. */
  Tracer NOOP =
      new Tracer() {
        @Override
        public Span start(String name, Map<String, String> attributes, List<String> links) {
          return new Span() {
            public void attribute(String key, String value) {}

            public void attribute(String key, long value) {}

            public void attribute(String key, boolean value) {}

            public void event(String name, Map<String, String> attributes) {}

            public void error(Throwable error) {}

            public String traceparent() {
              return null;
            }

            public String traceId() {
              return null;
            }

            public String spanId() {
              return null;
            }

            public void close() {}
          };
        }

        @Override
        public String currentTraceparent() {
          return null;
        }
      };
}
