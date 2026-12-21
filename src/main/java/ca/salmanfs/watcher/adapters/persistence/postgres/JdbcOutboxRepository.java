package ca.salmanfs.watcher.adapters.persistence.postgres;

import static ca.salmanfs.watcher.adapters.persistence.postgres.Sql.ts;

import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.application.port.OutboxRepository;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** The transactional outbox in PostgreSQL. */
public final class JdbcOutboxRepository implements OutboxRepository {

  private static final int MAX_ERROR_LENGTH = 1_000;

  private final JdbcClient jdbc;
  private final OutboxPayloadCodec codec;

  public JdbcOutboxRepository(JdbcClient jdbc, JsonMapper json) {
    this.jdbc = jdbc;
    this.codec = new OutboxPayloadCodec(json);
  }

  @Override
  public void add(OutboxEvent event, String traceContext) {
    jdbc.sql(
            """
            INSERT INTO outbox (
                event_id, sink, event_type, payload, status, attempts, next_attempt_at,
                trace_context, created_at)
            VALUES (
                :eventId, :sink, :eventType, CAST(:payload AS jsonb), 'PENDING', 0, :createdAt,
                :traceContext, :createdAt)
            """)
        .param("eventId", event.eventId())
        .param("sink", event.sink())
        .param("eventType", event.type())
        .param("payload", codec.encode(event))
        .param("createdAt", ts(event.occurredAt()), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("traceContext", traceContext, Types.VARCHAR)
        .update();
  }

  @Override
  public List<OutboxEntry> claimDue(String sink, Instant now, int limit) {
    // SKIP LOCKED lets a concurrent dispatcher take other rows instead of waiting on these.
    return jdbc.sql(
            """
            SELECT id, sink, payload::text AS payload, attempts, trace_context, created_at
            FROM outbox
            WHERE sink = :sink AND status = 'PENDING' AND next_attempt_at <= :now
            ORDER BY id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """)
        .param("sink", sink)
        .param("now", ts(now), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("limit", limit)
        .query((rs, rowNum) ->
            new OutboxEntry(
                rs.getLong("id"),
                codec.decode(rs.getString("sink"), rs.getString("payload")),
                rs.getInt("attempts"),
                rs.getString("trace_context"),
                Sql.instant(rs, "created_at")))
        .list();
  }

  @Override
  public void markDelivered(long id, int attempts, Instant deliveredAt) {
    jdbc.sql(
            "UPDATE outbox SET status = 'DELIVERED', attempts = :attempts,"
                + " delivered_at = :deliveredAt, last_error = NULL WHERE id = :id")
        .param("attempts", attempts)
        .param("deliveredAt", ts(deliveredAt), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("id", id)
        .update();
  }

  @Override
  public void markForRetry(long id, int attempts, Instant nextAttemptAt, String error) {
    jdbc.sql(
            "UPDATE outbox SET attempts = :attempts, next_attempt_at = :nextAttemptAt,"
                + " last_error = :error WHERE id = :id")
        .param("attempts", attempts)
        .param("nextAttemptAt", ts(nextAttemptAt), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("error", truncate(error), Types.VARCHAR)
        .param("id", id)
        .update();
  }

  @Override
  public void markFailed(long id, int attempts, String error) {
    jdbc.sql(
            "UPDATE outbox SET status = 'FAILED', attempts = :attempts, last_error = :error"
                + " WHERE id = :id")
        .param("attempts", attempts)
        .param("error", truncate(error), Types.VARCHAR)
        .param("id", id)
        .update();
  }

  @Override
  public void markSuppressed(long id, int attempts, Instant suppressedAt, String reason) {
    jdbc.sql(
            "UPDATE outbox SET status = 'SUPPRESSED', attempts = :attempts,"
                + " delivered_at = :suppressedAt, last_error = :reason WHERE id = :id")
        .param("attempts", attempts)
        .param("suppressedAt", ts(suppressedAt), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("reason", truncate(reason), Types.VARCHAR)
        .param("id", id)
        .update();
  }

  @Override
  public int countPending() {
    return jdbc.sql("SELECT count(*) FROM outbox WHERE status = 'PENDING'")
        .query(Integer.class)
        .single();
  }

  @Override
  public int deleteDeliveredBefore(Instant cutoff) {
    return jdbc.sql(
            "DELETE FROM outbox WHERE status IN ('DELIVERED', 'SUPPRESSED') AND delivered_at <"
                + " :cutoff")
        .param("cutoff", ts(cutoff), Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }

  private static String truncate(String error) {
    return error == null || error.length() <= MAX_ERROR_LENGTH
        ? error
        : error.substring(0, MAX_ERROR_LENGTH);
  }
}
