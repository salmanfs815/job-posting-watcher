package ca.salmanfs.watcher.domain;

import java.util.Locale;

/** Applicant tracking systems whose public job-board APIs the watcher can poll. */
public enum Platform {
  GREENHOUSE,
  LEVER,
  ASHBY;

  /** Lower-case identifier used in keys, configuration and the shared contract. */
  public String id() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static Platform fromId(String id) {
    if (id != null) {
      for (Platform platform : values()) {
        if (platform.id().equals(id.trim().toLowerCase(Locale.ROOT))) {
          return platform;
        }
      }
    }
    throw new IllegalArgumentException(
        "Unknown platform '" + id + "' (expected greenhouse, lever or ashby)");
  }
}
