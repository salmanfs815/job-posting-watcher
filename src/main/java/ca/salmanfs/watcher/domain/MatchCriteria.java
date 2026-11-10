package ca.salmanfs.watcher.domain;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The standalone user's filter for which new postings are worth an email.
 *
 * <ul>
 *   <li><b>includeKeywords</b>: at least one must appear (in the title, or in the title or
 *       description when {@code titleOnly} is false). Empty means "everything".
 *   <li><b>excludeKeywords</b>: none may appear in the <em>title</em>. Excludes are seniority and
 *       role filters ("intern", "staff"); applying them to descriptions would reject nearly every
 *       posting that mentions "our staff" or "internal tools".
 *   <li><b>locations</b>: at least one posting location must contain one of these, ignoring case
 *       and punctuation ("Remote - Canada" matches "Remote, Canada"). Empty means "anywhere".
 *   <li><b>remote</b>: {@code ANY}, or the exact workplace type required.
 * </ul>
 *
 * Keywords match whole words only, so {@code java} does not match "JavaScript" and {@code intern}
 * does not match "internal".
 */
public record MatchCriteria(
    List<String> includeKeywords,
    List<String> excludeKeywords,
    boolean titleOnly,
    List<String> locations,
    RemoteFilter remote) {

  /** Which workplace arrangements are acceptable. */
  public enum RemoteFilter {
    ANY,
    REMOTE,
    HYBRID,
    ONSITE;

    public static RemoteFilter fromId(String id) {
      if (id == null || id.isBlank()) {
        return ANY;
      }
      try {
        return valueOf(id.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(
            "Unknown remote filter '" + id + "' (expected any, remote, hybrid or onsite)");
      }
    }

    boolean accepts(RemoteType type) {
      return switch (this) {
        case ANY -> true;
        case REMOTE -> type == RemoteType.REMOTE;
        case HYBRID -> type == RemoteType.HYBRID;
        case ONSITE -> type == RemoteType.ONSITE;
      };
    }
  }

  public MatchCriteria {
    includeKeywords = clean(includeKeywords);
    excludeKeywords = clean(excludeKeywords);
    locations = clean(locations);
    remote = remote == null ? RemoteFilter.ANY : remote;
  }

  /** Criteria that accept every posting. */
  public static MatchCriteria matchAll() {
    return new MatchCriteria(List.of(), List.of(), false, List.of(), RemoteFilter.ANY);
  }

  public boolean matches(Posting posting) {
    return remote.accepts(posting.remote())
        && matchesLocation(posting)
        && !containsAny(posting.title(), excludeKeywords)
        && matchesInclude(posting);
  }

  private boolean matchesInclude(Posting posting) {
    if (includeKeywords.isEmpty()) {
      return true;
    }
    return containsAny(posting.title(), includeKeywords)
        || (!titleOnly && containsAny(posting.descriptionText(), includeKeywords));
  }

  private boolean matchesLocation(Posting posting) {
    if (locations.isEmpty()) {
      return true;
    }
    List<String> wanted = locations.stream().map(MatchCriteria::normalizeLocation).toList();
    return posting.locations().stream()
        .map(MatchCriteria::normalizeLocation)
        .anyMatch(actual -> wanted.stream().anyMatch(actual::contains));
  }

  private static boolean containsAny(String text, List<String> keywords) {
    if (text == null || text.isEmpty()) {
      return false;
    }
    return keywords.stream().anyMatch(keyword -> wholeWord(keyword).matcher(text).find());
  }

  private static Pattern wholeWord(String keyword) {
    return Pattern.compile(
        "(?<![\\p{L}\\p{N}])" + Pattern.quote(keyword) + "(?![\\p{L}\\p{N}])",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  }

  private static String normalizeLocation(String location) {
    return location.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
  }

  private static List<String> clean(List<String> values) {
    if (values == null) {
      return List.of();
    }
    return values.stream()
        .filter(value -> value != null && !value.isBlank())
        .map(String::strip)
        .distinct()
        .toList();
  }
}
