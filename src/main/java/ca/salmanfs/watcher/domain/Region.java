package ca.salmanfs.watcher.domain;

import java.util.Locale;

/** Hosting region of a board. Only Lever distinguishes regions; everything else is global. */
public enum Region {
  GLOBAL,
  EU;

  public String id() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static Region fromId(String id) {
    if (id == null || id.isBlank()) {
      return GLOBAL;
    }
    for (Region region : values()) {
      if (region.id().equals(id.trim().toLowerCase(Locale.ROOT))) {
        return region;
      }
    }
    throw new IllegalArgumentException("Unknown region '" + id + "' (expected global or eu)");
  }
}
