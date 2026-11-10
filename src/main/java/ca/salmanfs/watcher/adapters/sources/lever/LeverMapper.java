package ca.salmanfs.watcher.adapters.sources.lever;

import ca.salmanfs.watcher.adapters.sources.lever.LeverDtos.Categories;
import ca.salmanfs.watcher.adapters.sources.lever.LeverDtos.LeverPosting;
import ca.salmanfs.watcher.adapters.sources.lever.LeverDtos.ListSection;
import ca.salmanfs.watcher.adapters.sources.lever.LeverDtos.SalaryRange;
import ca.salmanfs.watcher.adapters.sources.support.HtmlText;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.RemoteType;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** Maps a Lever posting to a normalized posting. */
final class LeverMapper {

  private LeverMapper() {}

  /**
   * @throws IllegalArgumentException when the posting lacks an id or a title
   */
  static Posting toPosting(CompanyBoard board, LeverPosting posting) {
    if (posting.id() == null || posting.id().isBlank()) {
      throw new IllegalArgumentException("Lever posting without an id");
    }
    Categories categories = posting.categories();
    return Posting.builder(board.keyFor(posting.id()))
        // Lever's API does not return the company name.
        .company(board.companyName())
        .title(posting.text())
        .locations(locations(categories))
        .remote(RemoteType.fromLabel(posting.workplaceType()))
        .department(department(categories))
        .employmentType(categories == null ? null : categories.commitment())
        .compensation(compensation(posting.salaryRange()))
        .url(posting.hostedUrl())
        .applyUrl(posting.applyUrl())
        .descriptionText(description(posting))
        .publishedAt(posting.createdAt() == null ? null : Instant.ofEpochMilli(posting.createdAt()))
        // Lever exposes no "updated at"; changes are detected through the content hash.
        .build();
  }

  private static List<String> locations(Categories categories) {
    if (categories == null) {
      return List.of();
    }
    if (categories.allLocations() != null && !categories.allLocations().isEmpty()) {
      return categories.allLocations();
    }
    return categories.location() == null ? List.of() : List.of(categories.location());
  }

  private static String department(Categories categories) {
    if (categories == null) {
      return null;
    }
    return categories.department() == null || categories.department().isBlank()
        ? categories.team()
        : categories.department();
  }

  private static Compensation compensation(SalaryRange range) {
    if (range == null) {
      return null;
    }
    return Compensation.ofNullable(
        range.min(), range.max(), range.currency(), interval(range.interval()));
  }

  /** Lever intervals look like {@code per-year-salary} or {@code per-hour-wage}. */
  static String interval(String leverInterval) {
    if (leverInterval == null || leverInterval.isBlank()) {
      return null;
    }
    String[] parts = leverInterval.toLowerCase(Locale.ROOT).split("-");
    return parts.length >= 2 && parts[0].equals("per") ? parts[1] : leverInterval;
  }

  /** The opening text, each titled list ("Responsibilities", ...), then the closing text. */
  private static String description(LeverPosting posting) {
    StringBuilder text = new StringBuilder();
    text.append(
        posting.descriptionPlain() != null
            ? HtmlText.tidy(posting.descriptionPlain())
            : HtmlText.toText(posting.description()));
    if (posting.lists() != null) {
      for (ListSection section : posting.lists()) {
        text.append("\n\n");
        if (section.text() != null) {
          text.append(section.text().strip()).append('\n');
        }
        text.append(HtmlText.toText(section.content()));
      }
    }
    String additional =
        posting.additionalPlain() != null
            ? HtmlText.tidy(posting.additionalPlain())
            : HtmlText.toText(posting.additional());
    if (!additional.isEmpty()) {
      text.append("\n\n").append(additional);
    }
    return HtmlText.tidy(text.toString());
  }
}
