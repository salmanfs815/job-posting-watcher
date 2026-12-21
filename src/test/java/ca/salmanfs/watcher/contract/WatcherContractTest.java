package ca.salmanfs.watcher.contract;

import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.adapters.sources.support.ContractPayloadCodec;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.TestPostings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Validates what the watcher sends and expects against the shared contract file ({@code
 * contracts/watcher-assistant.openapi.yaml}, identical in both repos): required fields, enums and
 * the 100-event cap are read from the file, so a contract change that the code does not follow
 * fails here.
 */
class WatcherContractTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static JsonNode contract() throws Exception {
    Path path = Path.of("contracts/watcher-assistant.openapi.yaml");
    assertThat(path).exists();
    return YAMLMapper.builder().build().readTree(Files.readString(path));
  }

  private static List<String> required(JsonNode contract, String schema) {
    List<String> fields = new java.util.ArrayList<>();
    contract
        .path("components")
        .path("schemas")
        .path(schema)
        .path("required")
        .forEach(node -> fields.add(node.asString()));
    return fields;
  }

  private static List<String> enumValues(JsonNode contract, String schema) {
    List<String> values = new java.util.ArrayList<>();
    contract
        .path("components")
        .path("schemas")
        .path(schema)
        .path("enum")
        .forEach(node -> values.add(node.asString()));
    return values;
  }

  @Test
  void contractDefinesBothEndpointsAndTheBatchCap() throws Exception {
    JsonNode contract = contract();
    assertThat(contract.path("paths").has("/internal/watch-targets")).isTrue();
    assertThat(contract.path("paths").has("/internal/postings:batch")).isTrue();
    int maxItems =
        contract
            .path("components")
            .path("schemas")
            .path("PostingsBatch")
            .path("properties")
            .path("events")
            .path("maxItems")
            .asInt();
    assertThat(maxItems).isEqualTo(100);
  }

  @Test
  void createdAndClosedEventsMatchTheContractShape() throws Exception {
    JsonNode contract = contract();
    ContractPayloadCodec codec = new ContractPayloadCodec(JSON);
    OutboxEvent created =
        OutboxEvent.of(
            UUID.randomUUID(),
            "assistant",
            new PostingChange.Created(TestPostings.posting("1")),
            Instant.now());
    OutboxEvent closed =
        OutboxEvent.of(
            UUID.randomUUID(),
            "assistant",
            new PostingChange.Closed(TestPostings.ACME.keyFor("1")),
            Instant.now());

    for (OutboxEvent event : List.of(created, closed)) {
      JsonNode node = codec.encodeNode(event);
      for (String field : required(contract, "PostingEvent")) {
        assertThat(node.has(field)).as("event field %s", field).isTrue();
      }
      assertThat(enumValues(contract, "Platform"))
          .contains(node.path("target").path("platform").asString());
      for (String field : required(contract, "Posting")) {
        assertThat(node.path("posting").has(field)).as("posting field %s", field).isTrue();
      }
    }
    // Closed carries identity only, per the contract description.
    JsonNode closedPosting = codec.encodeNode(closed).path("posting");
    assertThat(closedPosting.size()).isEqualTo(3);
    // Created carries every posting field the contract names.
    JsonNode createdPosting = codec.encodeNode(created).path("posting");
    contract
        .path("components")
        .path("schemas")
        .path("Posting")
        .path("properties")
        .propertyNames()
        .forEach(field -> assertThat(createdPosting.has(field)).as(field).isTrue());
  }

  @Test
  void resultAndTargetShapesMatchTheContract() throws Exception {
    JsonNode contract = contract();
    JsonNode results =
        JSON.readTree(
            "{\"results\":[{\"eventId\":\""
                + UUID.randomUUID()
                + "\",\"status\":\"applied\",\"error\":null}]}");
    for (String field : required(contract, "BatchResults")) {
      assertThat(results.has(field)).isTrue();
    }
    JsonNode result = results.path("results").get(0);
    for (String field : required(contract, "EventResult")) {
      assertThat(result.has(field)).isTrue();
    }
    List<String> statuses = new java.util.ArrayList<>();
    contract
        .path("components")
        .path("schemas")
        .path("EventResult")
        .path("properties")
        .path("status")
        .path("enum")
        .forEach(node -> statuses.add(node.asString()));
    assertThat(statuses).containsExactlyInAnyOrder("applied", "duplicate", "rejected");

    JsonNode targets =
        JSON.readTree(
            "{\"companyBoards\":[{\"platform\":\"lever\",\"token\":\"labs\",\"region\":\"eu\"}]}");
    for (String field : required(contract, "WatchTargets")) {
      assertThat(targets.has(field)).isTrue();
    }
    assertThat(enumValues(contract, "Region"))
        .contains(targets.path("companyBoards").get(0).path("region").asString());
  }
}
