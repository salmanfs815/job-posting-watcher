package ca.salmanfs.watcher.application.port;

import java.time.Instant;

/**
 * A claimed outbox row, ready for delivery.
 *
 * @param attempts delivery attempts made so far
 * @param traceContext W3C {@code traceparent} of the run that created the row, if recorded
 */
public record OutboxEntry(
    long id, OutboxEvent event, int attempts, String traceContext, Instant createdAt) {}
