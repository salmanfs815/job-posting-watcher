package ca.salmanfs.watcher.domain;

import java.util.Locale;

/** Workplace arrangement of a posting, normalized across platforms. */
public enum RemoteType {
  ONSITE,
  HYBRID,
  REMOTE,
  UNKNOWN;

  public String id() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** Lenient parse of platform values such as {@code Remote}, {@code on-site} or {@code OnSite}. */
  public static RemoteType fromLabel(String label) {
    if (label == null) {
      return UNKNOWN;
    }
    String normalized = label.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    return switch (normalized) {
      case "remote" -> REMOTE;
      case "hybrid" -> HYBRID;
      case "onsite", "inoffice", "office" -> ONSITE;
      default -> UNKNOWN;
    };
  }
}
