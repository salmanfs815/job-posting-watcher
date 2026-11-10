package ca.salmanfs.watcher.adapters.sources.support;

import ca.salmanfs.watcher.application.port.BoardFetchException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/** JSON and timestamp parsing shared by the board clients. */
public final class BoardJson {

  private static final ObjectMapper MAPPER =
      JsonMapper.builder()
          // Boards add fields without notice; only the ones we map matter.
          .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .build();

  private BoardJson() {}

  /**
   * Parses a response body.
   *
   * @throws BoardFetchException when the body is not the JSON shape the board normally returns
   */
  public static <T> T parse(String body, TypeReference<T> type, String what) {
    try {
      T value = MAPPER.readValue(body, type);
      if (value == null) {
        throw new BoardFetchException(what + " returned an empty JSON document");
      }
      return value;
    } catch (JsonProcessingException e) {
      throw new BoardFetchException(
          what + " returned JSON this client does not understand: " + e.getOriginalMessage(), e);
    }
  }

  /** Parses an ISO-8601 timestamp with offset; null when absent or unparseable. */
  public static Instant timestamp(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return OffsetDateTime.parse(value.trim()).toInstant();
    } catch (DateTimeParseException e) {
      return null;
    }
  }
}
