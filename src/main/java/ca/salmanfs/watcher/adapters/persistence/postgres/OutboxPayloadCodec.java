package ca.salmanfs.watcher.adapters.persistence.postgres;

import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.ContentHash;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingKey;
import ca.salmanfs.watcher.domain.RemoteType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Stores outbox events as JSON in the exact shape of an event in the shared watcher/assistant
 * contract ({@code POST /internal/postings:batch}), so a stored payload can be sent as it is.
 */
final class OutboxPayloadCodec {

  private final ObjectMapper json;

  OutboxPayloadCodec(ObjectMapper json) {
    this.json = json;
  }

  String encode(OutboxEvent event) {
    ObjectNode root = json.createObjectNode();
    root.put("eventId", event.eventId().toString());
    root.put("type", event.type());
    root.put("occurredAt", event.occurredAt().toString());
    ObjectNode target = root.putObject("target");
    target.put("platform", event.key().platform().id());
    target.put("token", event.key().token());

    ObjectNode posting = root.putObject("posting");
    posting.put("key", event.key().value());
    posting.put("platform", event.key().platform().id());
    posting.put("externalId", event.key().externalId());
    if (event.posting() != null) {
      writePosting(posting, event.posting());
    }
    try {
      return json.writeValueAsString(root);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot serialize outbox event " + event.eventId(), e);
    }
  }

  OutboxEvent decode(String sink, String payload) {
    JsonNode root;
    try {
      root = json.readTree(payload);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Outbox payload is not valid JSON", e);
    }
    JsonNode postingNode = root.path("posting");
    PostingKey key = PostingKey.parse(postingNode.path("key").asText());
    return new OutboxEvent(
        UUID.fromString(root.path("eventId").asText()),
        sink,
        root.path("type").asText(),
        Instant.parse(root.path("occurredAt").asText()),
        key,
        postingNode.has("title") ? readPosting(key, postingNode) : null);
  }

  private static void writePosting(ObjectNode node, Posting posting) {
    node.put("company", posting.company());
    node.put("title", posting.title());
    ArrayNode locations = node.putArray("locations");
    posting.locations().forEach(locations::add);
    node.put("remote", posting.remote().id());
    node.put("department", posting.department());
    node.put("employmentType", posting.employmentType());
    Compensation compensation = posting.compensation();
    if (compensation == null) {
      node.putNull("compensation");
    } else {
      ObjectNode pay = node.putObject("compensation");
      pay.put("min", compensation.min());
      pay.put("max", compensation.max());
      pay.put("currency", compensation.currency());
      pay.put("interval", compensation.interval());
    }
    node.put("url", posting.url());
    node.put("applyUrl", posting.applyUrl());
    node.put("descriptionText", posting.descriptionText());
    node.put(
        "publishedAt", posting.publishedAt() == null ? null : posting.publishedAt().toString());
    node.put("updatedAt", posting.updatedAt() == null ? null : posting.updatedAt().toString());
    node.put("contentHash", posting.contentHash().value());
  }

  private static Posting readPosting(PostingKey key, JsonNode node) {
    List<String> locations = new ArrayList<>();
    node.path("locations").forEach(location -> locations.add(location.asText()));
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
        RemoteType.valueOf(node.path("remote").asText("unknown").toUpperCase(Locale.ROOT)),
        text(node, "department"),
        text(node, "employmentType"),
        compensation,
        text(node, "url"),
        text(node, "applyUrl"),
        text(node, "descriptionText"),
        instant(node, "publishedAt"),
        instant(node, "updatedAt"),
        new ContentHash(node.path("contentHash").asText()));
  }

  private static String text(JsonNode node, String field) {
    return node.hasNonNull(field) ? node.get(field).asText() : null;
  }

  private static Instant instant(JsonNode node, String field) {
    return node.hasNonNull(field) ? Instant.parse(node.get(field).asText()) : null;
  }
}
