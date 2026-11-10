package ca.salmanfs.watcher.adapters.sources.greenhouse;

import ca.salmanfs.watcher.adapters.sources.greenhouse.GreenhouseDtos.Job;
import ca.salmanfs.watcher.adapters.sources.support.BoardJson;
import ca.salmanfs.watcher.adapters.sources.support.HtmlText;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.RemoteType;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Maps a Greenhouse job to a normalized posting. */
final class GreenhouseMapper {

  private GreenhouseMapper() {}

  /**
   * @throws IllegalArgumentException when the job lacks an id or a title
   */
  static Posting toPosting(CompanyBoard board, Job job) {
    if (job.id() == null) {
      throw new IllegalArgumentException("Greenhouse job without an id");
    }
    List<String> locations = locations(job);
    return Posting.builder(board.keyFor(String.valueOf(job.id())))
        .company(
            job.companyName() == null || job.companyName().isBlank()
                ? board.companyName()
                : job.companyName())
        .title(job.title())
        .locations(locations)
        .remote(remote(locations))
        .department(
            job.departments() == null || job.departments().isEmpty()
                ? null
                : job.departments().getFirst().name())
        // Greenhouse's board API has no employment type or structured pay; both stay unset.
        .url(job.absoluteUrl())
        .applyUrl(job.absoluteUrl())
        .descriptionText(HtmlText.fromEscapedHtml(job.content()))
        .publishedAt(BoardJson.timestamp(job.firstPublished()))
        .updatedAt(BoardJson.timestamp(job.updatedAt()))
        .build();
  }

  /** Greenhouse puts several locations in one string: "Remote, Canada; Remote, United States". */
  private static List<String> locations(Job job) {
    if (job.location() == null || job.location().name() == null) {
      return List.of();
    }
    return Arrays.stream(job.location().name().split(";"))
        .map(String::strip)
        .filter(location -> !location.isEmpty())
        .toList();
  }

  /**
   * Greenhouse has no workplace-type field, so the only signal is the wording of the location. All
   * locations must agree; otherwise the arrangement is unknown.
   */
  private static RemoteType remote(List<String> locations) {
    if (locations.isEmpty()) {
      return RemoteType.UNKNOWN;
    }
    if (locations.stream().allMatch(location -> mentions(location, "remote"))) {
      return RemoteType.REMOTE;
    }
    if (locations.stream().allMatch(location -> mentions(location, "hybrid"))) {
      return RemoteType.HYBRID;
    }
    return RemoteType.UNKNOWN;
  }

  private static boolean mentions(String location, String word) {
    return location.toLowerCase(Locale.ROOT).contains(word);
  }
}
