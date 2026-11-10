package ca.salmanfs.watcher.domain;

import java.time.Instant;
import java.util.List;

/** Builders for postings used across tests. */
public final class TestPostings {

  public static final CompanyBoard ACME = CompanyBoard.of(Platform.GREENHOUSE, "acme");

  private TestPostings() {}

  public static Posting.Builder posting(String externalId, String title) {
    return Posting.builder(ACME.keyFor(externalId))
        .company("Acme")
        .title(title)
        .locations(List.of("Vancouver, BC"))
        .remote(RemoteType.HYBRID)
        .department("Engineering")
        .url("https://example.com/jobs/" + externalId)
        .applyUrl("https://example.com/jobs/" + externalId + "/apply")
        .descriptionText("Build integration services in Java.")
        .publishedAt(Instant.parse("2026-11-01T00:00:00Z"));
  }

  public static Posting posting(String externalId) {
    return posting(externalId, "Backend Engineer " + externalId).build();
  }
}
