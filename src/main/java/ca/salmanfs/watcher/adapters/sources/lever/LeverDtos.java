package ca.salmanfs.watcher.adapters.sources.lever;

import java.math.BigDecimal;
import java.util.List;

/**
 * The parts of a Lever posting this client reads. Shape verified against the live API on 2026-11-09
 * (see {@code src/test/resources/fixtures/lever}).
 */
final class LeverDtos {

  private LeverDtos() {}

  record LeverPosting(
      String id,
      String text,
      Categories categories,
      Long createdAt,
      String descriptionPlain,
      String description,
      List<ListSection> lists,
      String additionalPlain,
      String additional,
      String hostedUrl,
      String applyUrl,
      String workplaceType,
      SalaryRange salaryRange) {}

  record Categories(
      String commitment,
      String department,
      String location,
      String team,
      List<String> allLocations) {}

  record ListSection(String text, String content) {}

  record SalaryRange(BigDecimal min, BigDecimal max, String currency, String interval) {}
}
