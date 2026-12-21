package ca.salmanfs.watcher.adapters.targets.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.adapters.sources.support.AssistantHttpClient;
import ca.salmanfs.watcher.application.port.Tracer;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Region;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AssistantWatchTargetSourceTest {

  private static AssistantWatchTargetSource source(AssistantHttpClient.Response response) {
    AssistantHttpClient client =
        new AssistantHttpClient(
            "http://assistant.test",
            "secret",
            Duration.ofSeconds(1),
            Duration.ofSeconds(1),
            "test",
            Tracer.NOOP,
            Instant::now) {
          @Override
          public Response get(String path) {
            return response;
          }
        };
    return new AssistantWatchTargetSource(client, JsonMapper.builder().build());
  }

  @Test
  void loadsBoardsWithRegions() {
    var boards =
        source(
                new AssistantHttpClient.Response(
                    200,
                    "{\"companyBoards\":[{\"platform\":\"greenhouse\",\"token\":\"acme\"},"
                        + "{\"platform\":\"lever\",\"token\":\"labs\",\"region\":\"eu\"}]}",
                    null))
            .load();
    assertThat(boards).hasSize(2);
    assertThat(boards.get(0).platform()).isEqualTo(Platform.GREENHOUSE);
    assertThat(boards.get(0).region()).isEqualTo(Region.GLOBAL);
    assertThat(boards.get(1).region()).isEqualTo(Region.EU);
  }

  @Test
  void failureThrowsSoTheRunSkipsIngestionButStillDispatches() {
    assertThatThrownBy(() -> source(new AssistantHttpClient.Response(503, "down", null)).load())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("503");
  }
}
