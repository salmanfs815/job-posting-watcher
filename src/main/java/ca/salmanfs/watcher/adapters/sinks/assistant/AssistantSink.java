package ca.salmanfs.watcher.adapters.sinks.assistant;

import ca.salmanfs.watcher.adapters.sources.support.AssistantHttpClient;
import ca.salmanfs.watcher.adapters.sources.support.ContractPayloadCodec;
import ca.salmanfs.watcher.application.port.DeliveryResult;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.Sink;
import ca.salmanfs.watcher.domain.PostingChange;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Integrated-mode sink: pushes every change to the assistant's {@code POST
 * /internal/postings:batch} in batches of at most 100, applying the per-event results ({@code
 * applied}/{@code duplicate} = delivered, {@code rejected} = permanently failed).
 *
 * <p>Whole-request failures: 429 and 5xx are retryable (honouring {@code Retry-After}), so an
 * assistant outage loses nothing — rows stay pending and deliver on a later run. 401 is also
 * retryable: it means the shared secret is wrong or clocks are skewed, which an operator can fix,
 * after which the queued events should still deliver. Other 4xx are permanent.
 */
public final class AssistantSink implements Sink {

  public static final String NAME = "assistant";
  static final String BATCH_PATH = "/internal/postings:batch";

  private static final Logger log = LoggerFactory.getLogger(AssistantSink.class);

  private final AssistantHttpClient client;
  private final ContractPayloadCodec codec;
  private final JsonMapper json;

  public AssistantSink(AssistantHttpClient client, JsonMapper json) {
    this.client = client;
    this.json = json;
    this.codec = new ContractPayloadCodec(json);
  }

  @Override
  public String name() {
    return NAME;
  }

  /** The assistant gets every change; matching to users happens on its side. */
  @Override
  public boolean accepts(PostingChange change) {
    return true;
  }

  @Override
  public int maxBatchSize() {
    return 100;
  }

  @Override
  public Map<Long, DeliveryResult> deliver(List<OutboxEntry> entries) {
    String body = batchBody(entries);
    AssistantHttpClient.Response response;
    try {
      response = client.postJson(BATCH_PATH, body);
    } catch (ResourceAccessException e) {
      return all(entries, DeliveryResult.retry("Assistant unreachable: " + rootMessage(e)));
    }
    int status = response.status();
    if (status == 200) {
      return perEventResults(entries, response.body());
    }
    if (status == 429 || status >= 500 || status == 401) {
      Duration retryAfter = parseRetryAfter(response.retryAfter());
      String error =
          status == 401
              ? "Assistant rejected the HMAC signature (401): check the shared secret and clock"
              : "Assistant returned HTTP " + status;
      return all(entries, new DeliveryResult.Retry(error, retryAfter));
    }
    return all(
        entries,
        DeliveryResult.rejected(
            "Assistant returned HTTP " + status + ": " + excerpt(response.body())));
  }

  private String batchBody(List<OutboxEntry> entries) {
    ObjectNode root = json.createObjectNode();
    ArrayNode events = root.putArray("events");
    for (OutboxEntry entry : entries) {
      events.add(codec.encodeNode(entry.event()));
    }
    try {
      return json.writeValueAsString(root);
    } catch (JacksonException e) {
      throw new IllegalStateException("Cannot serialize assistant batch", e);
    }
  }

  private Map<Long, DeliveryResult> perEventResults(List<OutboxEntry> entries, String body) {
    Map<UUID, OutboxEntry> byEventId = new HashMap<>();
    entries.forEach(entry -> byEventId.put(entry.event().eventId(), entry));
    Map<Long, DeliveryResult> results = new HashMap<>();
    JsonNode root;
    try {
      root = json.readTree(body);
    } catch (JacksonException e) {
      return all(entries, DeliveryResult.retry("Assistant returned unparseable results"));
    }
    for (JsonNode result : root.path("results")) {
      UUID eventId;
      try {
        eventId = UUID.fromString(result.path("eventId").asString());
      } catch (IllegalArgumentException e) {
        continue;
      }
      OutboxEntry entry = byEventId.get(eventId);
      if (entry == null) {
        continue;
      }
      String status = result.path("status").asString();
      results.put(
          entry.id(),
          switch (status) {
            case "applied", "duplicate" -> DeliveryResult.delivered();
            case "rejected" ->
                DeliveryResult.rejected(
                    "Assistant rejected event: "
                        + (result.hasNonNull("error")
                            ? result.get("error").asString()
                            : "no reason given"));
            default ->
                DeliveryResult.retry("Assistant returned unknown result status '" + status + "'");
          });
    }
    if (results.size() < entries.size()) {
      log.warn(
          "Assistant returned {} results for {} events; the rest stay pending",
          results.size(),
          entries.size());
    }
    return results;
  }

  private static Map<Long, DeliveryResult> all(List<OutboxEntry> entries, DeliveryResult result) {
    Map<Long, DeliveryResult> results = new HashMap<>();
    entries.forEach(entry -> results.put(entry.id(), result));
    return results;
  }

  static Duration parseRetryAfter(String header) {
    if (header == null || header.isBlank()) {
      return null;
    }
    try {
      long seconds = Long.parseLong(header.strip());
      return seconds < 0 ? null : Duration.ofSeconds(seconds);
    } catch (NumberFormatException e) {
      return null; // HTTP-date form: the normal backoff applies instead.
    }
  }

  private static String excerpt(String body) {
    if (body == null) {
      return "";
    }
    String flat = body.replaceAll("\\s+", " ").strip();
    return flat.length() <= 200 ? flat : flat.substring(0, 200);
  }

  private static String rootMessage(Throwable error) {
    Throwable root = error;
    while (root.getCause() != null && root.getCause() != root) {
      root = root.getCause();
    }
    return root.getClass().getSimpleName()
        + (root.getMessage() == null ? "" : ": " + root.getMessage());
  }
}
