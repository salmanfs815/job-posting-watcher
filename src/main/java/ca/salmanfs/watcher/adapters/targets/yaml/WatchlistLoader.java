package ca.salmanfs.watcher.adapters.targets.yaml;

import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.MatchCriteria;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Region;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and validates {@code watchlist.yml}. Every problem is reported with the place in the file
 * and what is expected, so a typo fails the start-up instead of silently watching nothing.
 */
public final class WatchlistLoader {

  private static final ObjectMapper YAML =
      YAMLMapper.builder()
          // An unknown key is far more likely a typo than something to ignore.
          .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .build();

  private WatchlistLoader() {}

  public static Watchlist load(Path file) {
    if (!Files.isRegularFile(file)) {
      throw new InvalidWatchlistException(
          "Watchlist file not found: "
              + file.toAbsolutePath()
              + ". Copy watchlist.example.yml to that location or set WATCHER_WATCHLIST_PATH.");
    }
    try {
      return parse(Files.readString(file), file.toString());
    } catch (IOException e) {
      throw new InvalidWatchlistException(
          "Cannot read watchlist " + file + ": " + e.getMessage(), e);
    }
  }

  /**
   * @param source name of the document for error messages
   */
  public static Watchlist parse(String yaml, String source) {
    if (yaml == null || yaml.isBlank()) {
      throw new InvalidWatchlistException("Watchlist " + source + " is empty");
    }
    WatchlistFile file;
    try {
      file = YAML.readValue(yaml, WatchlistFile.class);
    } catch (JsonProcessingException e) {
      throw new InvalidWatchlistException(
          "Watchlist " + source + " is not valid: " + e.getOriginalMessage(), e);
    }
    if (file == null) {
      throw new InvalidWatchlistException("Watchlist " + source + " is empty");
    }

    List<String> problems = new ArrayList<>();
    List<CompanyBoard> boards = boards(file, problems);
    MatchCriteria criteria = criteria(file.criteria(), problems);
    if (!problems.isEmpty()) {
      throw new InvalidWatchlistException(
          "Watchlist " + source + " is invalid:\n  - " + String.join("\n  - ", problems));
    }

    WatchlistFile.Sinks sinks = file.sinks();
    WatchlistFile.Email email = sinks == null ? null : sinks.email();
    WatchlistFile.Assistant assistant = sinks == null ? null : sinks.assistant();
    return new Watchlist(
        boards,
        criteria,
        email == null ? null : email.enabled(),
        email == null ? null : email.to(),
        assistant == null ? null : assistant.enabled());
  }

  private static List<CompanyBoard> boards(WatchlistFile file, List<String> problems) {
    List<WatchlistFile.Board> entries =
        file.targets() == null || file.targets().companyBoards() == null
            ? List.of()
            : file.targets().companyBoards();
    if (entries.isEmpty()) {
      problems.add("targets.companyBoards must list at least one board");
    }
    Map<String, CompanyBoard> boards = new LinkedHashMap<>();
    for (int i = 0; i < entries.size(); i++) {
      WatchlistFile.Board entry = entries.get(i);
      String where = "targets.companyBoards[" + i + "]";
      if (entry == null || entry.platform() == null || entry.token() == null) {
        problems.add(where + " needs both 'platform' and 'token'");
        continue;
      }
      try {
        CompanyBoard board =
            new CompanyBoard(
                Platform.fromId(entry.platform()),
                entry.token().strip(),
                Region.fromId(entry.region()),
                entry.name());
        if (boards.putIfAbsent(board.targetKey(), board) != null) {
          problems.add(where + " duplicates " + board.targetKey());
        }
      } catch (IllegalArgumentException e) {
        problems.add(where + ": " + e.getMessage());
      }
    }
    return List.copyOf(boards.values());
  }

  private static MatchCriteria criteria(WatchlistFile.Criteria criteria, List<String> problems) {
    if (criteria == null) {
      return MatchCriteria.matchAll();
    }
    try {
      return new MatchCriteria(
          criteria.includeKeywords(),
          criteria.excludeKeywords(),
          Boolean.TRUE.equals(criteria.titleOnly()),
          criteria.locations(),
          MatchCriteria.RemoteFilter.fromId(criteria.remote()));
    } catch (IllegalArgumentException e) {
      problems.add("criteria: " + e.getMessage());
      return MatchCriteria.matchAll();
    }
  }

  /** The file exactly as written, before validation. */
  record WatchlistFile(Targets targets, Criteria criteria, Sinks sinks) {

    record Targets(List<Board> companyBoards) {}

    record Board(String platform, String token, String region, String name) {}

    record Criteria(
        List<String> includeKeywords,
        List<String> excludeKeywords,
        Boolean titleOnly,
        List<String> locations,
        String remote) {}

    record Sinks(Email email, Assistant assistant) {}

    record Email(Boolean enabled, String to) {}

    record Assistant(Boolean enabled) {}
  }
}
