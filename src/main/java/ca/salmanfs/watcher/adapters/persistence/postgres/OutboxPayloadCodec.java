package ca.salmanfs.watcher.adapters.persistence.postgres;

import ca.salmanfs.watcher.adapters.sources.support.ContractPayloadCodec;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.ContentHash;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingKey;
import ca.salmanfs.watcher.domain.RemoteType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores outbox events as JSON in the exact shape of an event in the shared watcher/assistant
 * contract ({@code POST /internal/postings:batch}), so a stored payload can be sent as it is.
 */
final class OutboxPayloadCodec {

  private final JsonMapper json;

  OutboxPayloadCodec(JsonMapper json) {
    this.json = json;
  }

  String encode(OutboxEvent event) {
    return new ContractPayloadCodec(json).encode(event);
  }

  OutboxEvent decode(String sink, String payload) {
    JsonNode root;
    try {
      root = json.readTree(payload);
    } catch (JacksonException e) {
      throw new IllegalStateException("Outbox payload is not valid JSON", e);
    }
    JsonNode postingNode = root.path("posting");
    PostingKey key = PostingKey.parse(postingNode.path("key").asString());
    return new OutboxEvent(
        UUID.fromString(root.path("eventId").asString()),
        sink,
        root.path("type").asString(),
        Instant.parse(root.path("occurredAt").asString()),
        key,
        postingNode.has("title") ? readPosting(key, postingNode) : null);
  }

  private static Posting readPosting(PostingKey key, JsonNode node) {
    List<String> locations = new ArrayList<>();
    node.path("locations").forEach(location -> locations.add(location.asString()));
    JsonNode pay = node.path("compensation");
    Compensation compensation =
        pay.isObject()
            ? new Compensation(
                pay.hasNonNull("min") ? pay.get("min").decimalValue() : null,
                pay.hasNonNull("max") ? pay.get("max").decimalValue() : null,
                text(pay, "currency"),
                text(pay, "interval"))
            : null;
    return new Posting(
        key,
        text(node, "company"),
        text(node, "title"),
        locations,
        RemoteType.valueOf(node.path("remote").asString("unknown").toUpperCase(Locale.ROOT)),
        text(node, "department"),
        text(node, "employmentType"),
        compensation,
        text(node, "url"),
        text(node, "applyUrl"),
        text(node, "descriptionText"),
        instant(node, "publishedAt"),
        instant(node, "updatedAt"),
        new ContentHash(node.path("contentHash").asString()));
  }

  private static String text(JsonNode node, String field) {
    return node.hasNonNull(field) ? node.get(field).asString() : null;
  }

  private static Instant instant(JsonNode node, String field) {
    return node.hasNonNull(field) ? Instant.parse(node.get(field).asString()) : null;
  }
}
