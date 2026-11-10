package ca.salmanfs.watcher.adapters.targets.yaml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.domain.MatchCriteria.RemoteFilter;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Region;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WatchlistLoaderTest {

  private static final String EXAMPLE =
      """
      targets:
        companyBoards:
          - { platform: greenhouse, token: examplecorp, name: Example Corp }
          - { platform: lever, token: examplelabs, region: eu }
          - { platform: ashby, token: examplestartup }
      criteria:
        includeKeywords: ["backend", "java"]
        excludeKeywords: ["intern"]
        titleOnly: true
        locations: ["Vancouver"]
        remote: hybrid
      sinks:
        email:
          enabled: true
          to: you@example.com
        assistant:
          enabled: false
      """;

  @Test
  void parsesTheDocumentedFormat() {
    Watchlist watchlist = WatchlistLoader.parse(EXAMPLE, "test");

    assertThat(watchlist.boards())
        .extracting(board -> board.platform(), board -> board.token(), board -> board.region())
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(Platform.GREENHOUSE, "examplecorp", Region.GLOBAL),
            org.assertj.core.groups.Tuple.tuple(Platform.LEVER, "examplelabs", Region.EU),
            org.assertj.core.groups.Tuple.tuple(Platform.ASHBY, "examplestartup", Region.GLOBAL));
    assertThat(watchlist.boards().getFirst().companyName()).isEqualTo("Example Corp");
    assertThat(watchlist.criteria().includeKeywords()).containsExactly("backend", "java");
    assertThat(watchlist.criteria().titleOnly()).isTrue();
    assertThat(watchlist.criteria().remote()).isEqualTo(RemoteFilter.HYBRID);
    assertThat(watchlist.emailEnabled()).isTrue();
    assertThat(watchlist.emailTo()).isEqualTo("you@example.com");
    assertThat(watchlist.assistantEnabled()).isFalse();
  }

  @Test
  void criteriaAndSinksAreOptional() {
    Watchlist watchlist =
        WatchlistLoader.parse(
            "targets: { companyBoards: [ { platform: ashby, token: x } ] }", "test");

    assertThat(watchlist.criteria().includeKeywords()).isEmpty();
    assertThat(watchlist.emailEnabled()).isNull();
    assertThat(watchlist.assistantEnabled()).isNull();
  }

  @Test
  void collectsEveryProblemWithItsLocation() {
    String yaml =
        """
        targets:
          companyBoards:
            - { platform: workday, token: acme }
            - { platform: greenhouse }
            - { platform: greenhouse, token: acme, region: eu }
            - { platform: lever, token: acme }
            - { platform: lever, token: acme }
        criteria:
          remote: sometimes
        """;

    assertThatThrownBy(() -> WatchlistLoader.parse(yaml, "watchlist.yml"))
        .isInstanceOf(InvalidWatchlistException.class)
        .hasMessageContaining("targets.companyBoards[0]: Unknown platform 'workday'")
        .hasMessageContaining("targets.companyBoards[1] needs both 'platform' and 'token'")
        .hasMessageContaining("targets.companyBoards[2]: Region 'eu' is only supported for lever")
        .hasMessageContaining("targets.companyBoards[4] duplicates lever:acme")
        .hasMessageContaining("criteria: Unknown remote filter 'sometimes'");
  }

  @Test
  void rejectsUnknownKeysEmptyFilesAndNoBoards() {
    assertThatThrownBy(() -> WatchlistLoader.parse("targetz: {}", "w.yml"))
        .hasMessageContaining("Watchlist w.yml is not valid")
        .hasMessageContaining("targetz");
    assertThatThrownBy(() -> WatchlistLoader.parse("", "w.yml")).hasMessageContaining("empty");
    assertThatThrownBy(() -> WatchlistLoader.parse("targets: {}", "w.yml"))
        .hasMessageContaining("must list at least one board");
  }

  @Test
  void loadsFromDiskAndExplainsAMissingFile(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("watchlist.yml");
    Files.writeString(file, EXAMPLE);
    assertThat(WatchlistLoader.load(file).boards()).hasSize(3);

    assertThatThrownBy(() -> WatchlistLoader.load(dir.resolve("missing.yml")))
        .hasMessageContaining("Watchlist file not found")
        .hasMessageContaining("watchlist.example.yml");
  }

  @Test
  void yamlSourceReturnsTheBoards() {
    Watchlist watchlist = WatchlistLoader.parse(EXAMPLE, "test");
    assertThat(new YamlWatchTargetSource(watchlist).load()).isEqualTo(watchlist.boards());
    assertThat(Watchlist.empty().boards()).isEmpty();
  }
}
