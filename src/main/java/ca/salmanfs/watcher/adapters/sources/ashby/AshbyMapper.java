package ca.salmanfs.watcher.adapters.sources.ashby;

import ca.salmanfs.watcher.adapters.sources.ashby.AshbyDtos.Component;
import ca.salmanfs.watcher.adapters.sources.ashby.AshbyDtos.Job;
import ca.salmanfs.watcher.adapters.sources.ashby.AshbyDtos.SecondaryLocation;
import ca.salmanfs.watcher.adapters.sources.support.BoardJson;
import ca.salmanfs.watcher.adapters.sources.support.HtmlText;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.RemoteType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Maps an Ashby job to a normalized posting. */
final class AshbyMapper {

  private AshbyMapper() {}

  /** Unlisted jobs are reachable only by direct link; the employer chose not to advertise them. */
  static boolean isListed(Job job) {
    return !Boolean.FALSE.equals(job.isListed());
  }

  /**
   * @throws IllegalArgumentException when the job lacks an id or a title
   */
  static Posting toPosting(CompanyBoard board, Job job) {
    if (job.id() == null || job.id().isBlank()) {
      throw new IllegalArgumentException("Ashby job without an id");
    }
    return Posting.builder(board.keyFor(job.id()))
        // Ashby's API does not return the company name.
        .company(board.companyName())
        .title(job.title())
        .locations(locations(job))
        .remote(remote(job))
        .department(job.department() == null ? job.team() : job.department())
        .employmentType(job.employmentType())
        .compensation(compensation(job))
        .url(job.jobUrl())
        .applyUrl(job.applyUrl())
        .descriptionText(
            job.descriptionPlain() != null
                ? HtmlText.tidy(job.descriptionPlain())
                : HtmlText.toText(job.descriptionHtml()))
        .publishedAt(BoardJson.timestamp(job.publishedAt()))
        // Ashby exposes no "updated at"; changes are detected through the content hash.
        .build();
  }

  private static List<String> locations(Job job) {
    List<String> locations = new ArrayList<>();
    if (job.location() != null) {
      locations.add(job.location());
    }
    if (job.secondaryLocations() != null) {
      job.secondaryLocations().stream().map(SecondaryLocation::location).forEach(locations::add);
    }
    return locations;
  }

  private static RemoteType remote(Job job) {
    RemoteType fromType = RemoteType.fromLabel(job.workplaceType());
    if (fromType != RemoteType.UNKNOWN) {
      return fromType;
    }
    return Boolean.TRUE.equals(job.isRemote()) ? RemoteType.REMOTE : RemoteType.UNKNOWN;
  }

  /** The salary component of the summary, unless the employer opted out of displaying pay. */
  private static Compensation compensation(Job job) {
    if (Boolean.FALSE.equals(job.shouldDisplayCompensationOnJobPostings())
        || job.compensation() == null
        || job.compensation().summaryComponents() == null) {
      return null;
    }
    return job.compensation().summaryComponents().stream()
        .filter(component -> "Salary".equalsIgnoreCase(component.compensationType()))
        .filter(component -> component.minValue() != null || component.maxValue() != null)
        .findFirst()
        .map(AshbyMapper::toCompensation)
        .orElse(null);
  }

  private static Compensation toCompensation(Component component) {
    return Compensation.ofNullable(
        component.minValue(),
        component.maxValue(),
        component.currencyCode(),
        interval(component.interval()));
  }

  /** Ashby intervals look like {@code 1 YEAR} or {@code 1 HOUR}. */
  static String interval(String ashbyInterval) {
    if (ashbyInterval == null || ashbyInterval.isBlank() || ashbyInterval.equals("NONE")) {
      return null;
    }
    String normalized = ashbyInterval.strip().toLowerCase(Locale.ROOT);
    return normalized.startsWith("1 ") ? normalized.substring(2) : normalized;
  }
}
