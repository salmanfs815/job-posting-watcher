package ca.salmanfs.watcher.adapters.sources.ashby;

import java.math.BigDecimal;
import java.util.List;

/**
 * The parts of the Ashby job-board response this client reads. Shape verified against the live API
 * on 2026-11-09 (see {@code src/test/resources/fixtures/ashby}).
 */
final class AshbyDtos {

  private AshbyDtos() {}

  record Board(List<Job> jobs) {}

  record Job(
      String id,
      String title,
      String department,
      String team,
      String employmentType,
      String location,
      List<SecondaryLocation> secondaryLocations,
      String publishedAt,
      Boolean isListed,
      Boolean isRemote,
      String workplaceType,
      String jobUrl,
      String applyUrl,
      String descriptionHtml,
      String descriptionPlain,
      Boolean shouldDisplayCompensationOnJobPostings,
      CompensationSummary compensation) {}

  record SecondaryLocation(String location) {}

  record CompensationSummary(List<Component> summaryComponents) {}

  record Component(
      String compensationType,
      String interval,
      String currencyCode,
      BigDecimal minValue,
      BigDecimal maxValue) {}
}
