package ca.salmanfs.watcher.adapters.persistence.postgres;

import static ca.salmanfs.watcher.adapters.persistence.postgres.Sql.ts;

import ca.salmanfs.watcher.application.port.PostingRepository;
import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.ContentHash;
import ca.salmanfs.watcher.domain.KnownPosting;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingKey;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Postings in PostgreSQL, written with explicit SQL. */
public final class JdbcPostingRepository implements PostingRepository {

  private static final int IN_CLAUSE_CHUNK = 1_000;

  private static final String UPSERT =
      """
      INSERT INTO posting (
          key, target_key, platform, external_id, company, title, locations, remote, department,
          employment_type, compensation_min, compensation_max, compensation_currency,
          compensation_interval, url, apply_url, description_text, published_at, updated_at,
          content_hash, first_seen_at, last_seen_at, closed_at)
      VALUES (
          :key, :targetKey, :platform, :externalId, :company, :title, CAST(:locations AS jsonb),
          :remote, :department, :employmentType, :compensationMin, :compensationMax,
          :compensationCurrency, :compensationInterval, :url, :applyUrl, :descriptionText,
          :publishedAt, :updatedAt, :contentHash, :seenAt, :seenAt, NULL)
      ON CONFLICT (key) DO UPDATE SET
          company = EXCLUDED.company,
          title = EXCLUDED.title,
          locations = EXCLUDED.locations,
          remote = EXCLUDED.remote,
          department = EXCLUDED.department,
          employment_type = EXCLUDED.employment_type,
          compensation_min = EXCLUDED.compensation_min,
          compensation_max = EXCLUDED.compensation_max,
          compensation_currency = EXCLUDED.compensation_currency,
          compensation_interval = EXCLUDED.compensation_interval,
          url = EXCLUDED.url,
          apply_url = EXCLUDED.apply_url,
          description_text = EXCLUDED.description_text,
          published_at = EXCLUDED.published_at,
          updated_at = EXCLUDED.updated_at,
          content_hash = EXCLUDED.content_hash,
          last_seen_at = EXCLUDED.last_seen_at,
          closed_at = NULL
      """;

  private final JdbcClient jdbc;
  private final JsonMapper json;

  public JdbcPostingRepository(JdbcClient jdbc, JsonMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  public Map<PostingKey, KnownPosting> findKnownByTarget(String targetKey) {
    Map<PostingKey, KnownPosting> known = new HashMap<>();
    jdbc.sql(
            "SELECT key, content_hash, closed_at IS NOT NULL AS closed"
                + " FROM posting WHERE target_key = :targetKey")
        .param("targetKey", targetKey)
        .query((rs, rowNum) ->
            new KnownPosting(
                PostingKey.parse(rs.getString("key")),
                new ContentHash(rs.getString("content_hash")),
                rs.getBoolean("closed")))
        .list()
        .forEach(posting -> known.put(posting.key(), posting));
    return known;
  }

  @Override
  public void upsert(Posting posting, Instant seenAt) {
    Compensation compensation = posting.compensation();
    jdbc.sql(UPSERT)
        .param("key", posting.key().value())
        .param("targetKey", posting.key().targetKey())
        .param("platform", posting.platform().id())
        .param("externalId", posting.externalId())
        .param("company", posting.company())
        .param("title", posting.title())
        .param("locations", locationsJson(posting.locations()))
        .param("remote", posting.remote().id())
        .param("department", posting.department(), Types.VARCHAR)
        .param("employmentType", posting.employmentType(), Types.VARCHAR)
        .param("compensationMin", compensation == null ? null : compensation.min(), Types.NUMERIC)
        .param("compensationMax", compensation == null ? null : compensation.max(), Types.NUMERIC)
        .param(
            "compensationCurrency",
            compensation == null ? null : compensation.currency(),
            Types.VARCHAR)
        .param(
            "compensationInterval",
            compensation == null ? null : compensation.interval(),
            Types.VARCHAR)
        .param("url", posting.url(), Types.VARCHAR)
        .param("applyUrl", posting.applyUrl(), Types.VARCHAR)
        .param("descriptionText", posting.descriptionText())
        .param("publishedAt", ts(posting.publishedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("updatedAt", ts(posting.updatedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("contentHash", posting.contentHash().value())
        .param("seenAt", ts(seenAt), Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }

  @Override
  public void markClosed(PostingKey key, Instant closedAt) {
    jdbc.sql("UPDATE posting SET closed_at = :closedAt WHERE key = :key AND closed_at IS NULL")
        .param("closedAt", ts(closedAt), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("key", key.value())
        .update();
  }

  @Override
  public void markOpenSeen(String targetKey, Instant seenAt) {
    jdbc.sql(
            "UPDATE posting SET last_seen_at = :seenAt"
                + " WHERE target_key = :targetKey AND closed_at IS NULL")
        .param("seenAt", ts(seenAt), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("targetKey", targetKey)
        .update();
  }

  @Override
  public void markSeen(String targetKey, Collection<PostingKey> keys, Instant seenAt) {
    List<String> values = keys.stream().map(PostingKey::value).toList();
    for (int from = 0; from < values.size(); from += IN_CLAUSE_CHUNK) {
      List<String> chunk =
          new ArrayList<>(values.subList(from, Math.min(from + IN_CLAUSE_CHUNK, values.size())));
      jdbc.sql(
              "UPDATE posting SET last_seen_at = :seenAt"
                  + " WHERE target_key = :targetKey AND key IN (:keys)")
          .param("seenAt", ts(seenAt), Types.TIMESTAMP_WITH_TIMEZONE)
          .param("targetKey", targetKey)
          .param("keys", chunk)
          .update();
    }
  }

  @Override
  public int deleteClosedBefore(Instant cutoff) {
    return jdbc.sql("DELETE FROM posting WHERE closed_at IS NOT NULL AND closed_at < :cutoff")
        .param("cutoff", ts(cutoff), Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }

  private String locationsJson(List<String> locations) {
    try {
      return json.writeValueAsString(locations);
    } catch (JacksonException e) {
      throw new IllegalStateException("Cannot serialize posting locations", e);
    }
  }
}
