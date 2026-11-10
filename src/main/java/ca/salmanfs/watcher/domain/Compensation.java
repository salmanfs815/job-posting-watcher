package ca.salmanfs.watcher.domain;

import java.math.BigDecimal;

/**
 * Advertised pay range. Every component is optional because boards publish partial data.
 *
 * @param interval pay period in lower case, e.g. {@code year} or {@code hour}
 */
public record Compensation(BigDecimal min, BigDecimal max, String currency, String interval) {

  public Compensation {
    min = min == null ? null : min.stripTrailingZeros();
    max = max == null ? null : max.stripTrailingZeros();
    currency = blankToNull(currency);
    interval = blankToNull(interval);
  }

  /**
   * Returns {@code null} when there is no amount at all, so callers can store "no compensation".
   */
  public static Compensation ofNullable(
      BigDecimal min, BigDecimal max, String currency, String interval) {
    if (min == null && max == null) {
      return null;
    }
    return new Compensation(min, max, currency, interval);
  }

  /** Stable text form used for hashing, e.g. {@code 140000|170000|CAD|year}. */
  String canonical() {
    return plain(min)
        + "|"
        + plain(max)
        + "|"
        + nullToEmpty(currency)
        + "|"
        + nullToEmpty(interval);
  }

  private static String plain(BigDecimal value) {
    return value == null ? "" : value.toPlainString();
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
