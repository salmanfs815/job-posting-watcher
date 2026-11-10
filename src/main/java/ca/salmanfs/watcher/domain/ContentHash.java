package ca.salmanfs.watcher.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * SHA-256 over the fields of a posting that matter to a job seeker.
 *
 * <p>Timestamps and the company display name are deliberately excluded: Greenhouse bumps {@code
 * updated_at} for edits that change nothing visible, and that must not produce a {@code
 * posting.updated} event. Whitespace is collapsed and locations are sorted so cosmetic reshuffles
 * hash the same.
 */
public record ContentHash(String value) {

  private static final char SEPARATOR = '\u001F';

  public ContentHash {
    Objects.requireNonNull(value, "value");
    if (!value.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("Content hash must be 64 lower-case hex characters");
    }
  }

  public static ContentHash of(
      String title,
      List<String> locations,
      RemoteType remote,
      String department,
      String employmentType,
      Compensation compensation,
      String url,
      String applyUrl,
      String descriptionText) {
    StringBuilder material = new StringBuilder();
    append(material, title);
    append(
        material,
        String.join(";", locations.stream().map(ContentHash::normalize).sorted().toList()));
    append(material, remote.id());
    append(material, department);
    append(material, employmentType);
    append(material, compensation == null ? "" : compensation.canonical());
    append(material, url);
    append(material, applyUrl);
    append(material, descriptionText);
    return new ContentHash(sha256(material.toString()));
  }

  private static void append(StringBuilder material, String field) {
    material.append(normalize(field)).append(SEPARATOR);
  }

  private static String normalize(String value) {
    return value == null ? "" : value.strip().replaceAll("\\s+", " ");
  }

  private static String sha256(String material) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(material.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required by every Java runtime", e);
    }
  }

  @Override
  public String toString() {
    return value.toLowerCase(Locale.ROOT);
  }
}
