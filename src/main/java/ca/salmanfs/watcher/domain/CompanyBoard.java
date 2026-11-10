package ca.salmanfs.watcher.domain;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One company's job board on one platform: the unit the watcher fetches, isolates failures for and
 * detects closures within.
 *
 * @param displayName optional human-readable company name, used when the platform's API does not
 *     return one (Lever and Ashby do not)
 */
public record CompanyBoard(Platform platform, String token, Region region, String displayName) {

  private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

  public CompanyBoard {
    Objects.requireNonNull(platform, "platform");
    Objects.requireNonNull(token, "token");
    if (!TOKEN.matcher(token).matches()) {
      throw new IllegalArgumentException(
          "Invalid board token '" + token + "' (letters, digits, '.', '_' and '-' only)");
    }
    region = region == null ? Region.GLOBAL : region;
    if (region != Region.GLOBAL && platform != Platform.LEVER) {
      throw new IllegalArgumentException(
          "Region '" + region.id() + "' is only supported for lever boards, not " + platform.id());
    }
    displayName = displayName == null || displayName.isBlank() ? null : displayName.trim();
  }

  public static CompanyBoard of(Platform platform, String token) {
    return new CompanyBoard(platform, token, Region.GLOBAL, null);
  }

  /** Stable identifier of the board, e.g. {@code greenhouse:acme}. */
  public String targetKey() {
    return platform.id() + ":" + token;
  }

  /** The company name to show when the platform's API does not provide one. */
  public String companyName() {
    return displayName != null ? displayName : token;
  }

  public PostingKey keyFor(String externalId) {
    return new PostingKey(platform, token, externalId);
  }
}
