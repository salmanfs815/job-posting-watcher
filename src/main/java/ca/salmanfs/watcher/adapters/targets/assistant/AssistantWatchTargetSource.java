package ca.salmanfs.watcher.adapters.targets.assistant;

import ca.salmanfs.watcher.adapters.sources.support.AssistantHttpClient;
import ca.salmanfs.watcher.application.port.WatchTargetSource;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Region;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Integrated-mode target source: {@code GET /internal/watch-targets} on the assistant returns the
 * de-duplicated union of every board any user watches. A failure throws, so the run records it,
 * skips ingestion, and still dispatches whatever is already queued.
 */
public final class AssistantWatchTargetSource implements WatchTargetSource {

  static final String TARGETS_PATH = "/internal/watch-targets";

  private final AssistantHttpClient client;
  private final JsonMapper json;

  public AssistantWatchTargetSource(AssistantHttpClient client, JsonMapper json) {
    this.client = client;
    this.json = json;
  }

  @Override
  public List<CompanyBoard> load() {
    AssistantHttpClient.Response response = client.get(TARGETS_PATH);
    if (response.status() != 200) {
      throw new IllegalStateException(
          "Assistant watch-targets request failed with HTTP " + response.status());
    }
    JsonNode root;
    try {
      root = json.readTree(response.body());
    } catch (JacksonException e) {
      throw new IllegalStateException("Assistant watch-targets response is not valid JSON", e);
    }
    List<CompanyBoard> boards = new ArrayList<>();
    for (JsonNode board : root.path("companyBoards")) {
      boards.add(
          new CompanyBoard(
              Platform.fromId(board.path("platform").asString()),
              board.path("token").asString(),
              Region.fromId(board.hasNonNull("region") ? board.get("region").asString() : null),
              null));
    }
    return boards;
  }
}
