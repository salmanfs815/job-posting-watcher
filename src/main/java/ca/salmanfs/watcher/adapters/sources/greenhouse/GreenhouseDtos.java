package ca.salmanfs.watcher.adapters.sources.greenhouse;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * The parts of the Greenhouse job-board response this client reads. Shape verified against the live
 * API on 2026-11-09 (see {@code src/test/resources/fixtures/greenhouse}).
 */
final class GreenhouseDtos {

  private GreenhouseDtos() {}

  record Board(List<Job> jobs, Meta meta) {}

  record Meta(Integer total) {}

  record Job(
      Long id,
      String title,
      @JsonProperty("company_name") String companyName,
      Named location,
      List<Named> departments,
      List<Named> offices,
      @JsonProperty("absolute_url") String absoluteUrl,
      String content,
      @JsonProperty("first_published") String firstPublished,
      @JsonProperty("updated_at") String updatedAt) {}

  record Named(String name) {}
}
