package ca.salmanfs.watcher.domain;

import java.util.Objects;

/** Globally unique identity of a posting: {@code platform:token:externalId}. */
public record PostingKey(Platform platform, String token, String externalId) {

  public PostingKey {
    Objects.requireNonNull(platform, "platform");
    if (token == null || token.isBlank() || token.contains(":")) {
      throw new IllegalArgumentException("Invalid board token in posting key: '" + token + "'");
    }
    if (externalId == null || externalId.isBlank()) {
      throw new IllegalArgumentException("Posting key needs a non-blank external id");
    }
  }

  /** Parses the canonical form. The external id may itself contain colons. */
  public static PostingKey parse(String value) {
    Objects.requireNonNull(value, "value");
    String[] parts = value.split(":", 3);
    if (parts.length != 3) {
      throw new IllegalArgumentException(
          "Invalid posting key '" + value + "' (expected platform:token:externalId)");
    }
    return new PostingKey(Platform.fromId(parts[0]), parts[1], parts[2]);
  }

  public String value() {
    return platform.id() + ":" + token + ":" + externalId;
  }

  public String targetKey() {
    return platform.id() + ":" + token;
  }

  @Override
  public String toString() {
    return value();
  }
}
