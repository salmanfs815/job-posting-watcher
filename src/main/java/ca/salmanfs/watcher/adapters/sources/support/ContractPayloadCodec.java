package ca.salmanfs.watcher.adapters.sources.support;

import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.Posting;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Encodes an outbox event in the exact shape of an event in the shared watcher/assistant contract
 * ({@code contracts/watcher-assistant.openapi.yaml}), so a stored payload can be sent as it is.
 */
public final class ContractPayloadCodec {

  private final JsonMapper json;

  public ContractPayloadCodec(JsonMapper json) {
    this.json = json;
  }

  public ObjectNode encodeNode(OutboxEvent event) {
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
    return root;
  }

  public String encode(OutboxEvent event) {
    try {
      return json.writeValueAsString(encodeNode(event));
    } catch (JacksonException e) {
      throw new IllegalStateException("Cannot serialize outbox event " + event.eventId(), e);
    }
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
}
