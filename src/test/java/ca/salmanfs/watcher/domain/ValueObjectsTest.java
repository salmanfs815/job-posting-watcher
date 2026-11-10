package ca.salmanfs.watcher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ValueObjectsTest {

  @Test
  void postingKeyRoundTripsAndAllowsColonsInExternalId() {
    PostingKey key = PostingKey.parse("lever:acme:abc:123");
    assertThat(key.platform()).isEqualTo(Platform.LEVER);
    assertThat(key.token()).isEqualTo("acme");
    assertThat(key.externalId()).isEqualTo("abc:123");
    assertThat(key.value()).isEqualTo("lever:acme:abc:123");
    assertThat(key.targetKey()).isEqualTo("lever:acme");
    assertThat(key).hasToString("lever:acme:abc:123");
  }

  @Test
  void postingKeyRejectsMalformedValues() {
    assertThatThrownBy(() -> PostingKey.parse("greenhouse:acme"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> PostingKey.parse("workday:acme:1"))
        .hasMessageContaining("Unknown platform");
    assertThatThrownBy(() -> new PostingKey(Platform.ASHBY, "acme", " "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PostingKey(Platform.ASHBY, "a:b", "1"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void companyBoardValidatesTokenAndRegion() {
    CompanyBoard eu = new CompanyBoard(Platform.LEVER, "acme", Region.EU, "  Acme Inc  ");
    assertThat(eu.targetKey()).isEqualTo("lever:acme");
    assertThat(eu.companyName()).isEqualTo("Acme Inc");
    assertThat(CompanyBoard.of(Platform.ASHBY, "acme").companyName()).isEqualTo("acme");
    assertThat(new CompanyBoard(Platform.ASHBY, "acme", null, null).region())
        .isEqualTo(Region.GLOBAL);

    assertThatThrownBy(() -> new CompanyBoard(Platform.GREENHOUSE, "acme", Region.EU, null))
        .hasMessageContaining("only supported for lever");
    assertThatThrownBy(() -> CompanyBoard.of(Platform.GREENHOUSE, "../etc"))
        .hasMessageContaining("Invalid board token");
  }

  @Test
  void enumsParseLeniently() {
    assertThat(Platform.fromId(" Greenhouse ")).isEqualTo(Platform.GREENHOUSE);
    assertThatThrownBy(() -> Platform.fromId(null)).isInstanceOf(IllegalArgumentException.class);
    assertThat(Region.fromId(null)).isEqualTo(Region.GLOBAL);
    assertThat(Region.fromId("EU")).isEqualTo(Region.EU);
    assertThatThrownBy(() -> Region.fromId("apac")).hasMessageContaining("Unknown region");
  }

  @ParameterizedTest
  @CsvSource({
    "Remote, REMOTE",
    "remote, REMOTE",
    "Hybrid, HYBRID",
    "OnSite, ONSITE",
    "on-site, ONSITE",
    "In Office, ONSITE",
    "flexible, UNKNOWN",
  })
  void remoteTypeParsesPlatformLabels(String label, RemoteType expected) {
    assertThat(RemoteType.fromLabel(label)).isEqualTo(expected);
  }

  @Test
  void remoteTypeOfNullIsUnknown() {
    assertThat(RemoteType.fromLabel(null)).isEqualTo(RemoteType.UNKNOWN);
  }

  @Test
  void compensationNormalizesAndCanBeAbsent() {
    assertThat(Compensation.ofNullable(null, null, "CAD", "year")).isNull();
    Compensation pay = Compensation.ofNullable(new BigDecimal("140000.00"), null, " CAD ", " ");
    assertThat(pay.min()).isEqualByComparingTo("140000");
    assertThat(pay.currency()).isEqualTo("CAD");
    assertThat(pay.interval()).isNull();
    assertThat(pay.canonical()).isEqualTo("140000||CAD|");
  }

  @Test
  void contentHashIgnoresCosmeticDifferencesButNotMaterialOnes() {
    Posting base = TestPostings.posting("1", "Backend Engineer").build();
    Posting reshuffled =
        TestPostings.posting("1", "  Backend   Engineer ")
            .locations(List.of("Vancouver,  BC"))
            .updatedAt(java.time.Instant.parse("2026-11-08T00:00:00Z"))
            .build();
    Posting retitled = TestPostings.posting("1", "Senior Backend Engineer").build();

    assertThat(reshuffled.contentHash()).isEqualTo(base.contentHash());
    assertThat(retitled.contentHash()).isNotEqualTo(base.contentHash());
    assertThat(base.contentHash().value()).hasSize(64);
    assertThat(base.contentHash().toString()).isEqualTo(base.contentHash().value());
    assertThatThrownBy(() -> new ContentHash("nope")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void postingDefaultsBlankFields() {
    Posting posting =
        Posting.builder(TestPostings.ACME.keyFor("9"))
            .title(" Engineer ")
            .company(" ")
            .department(" ")
            .locations(null)
            .remote(null)
            .build();
    assertThat(posting.company()).isEqualTo("acme");
    assertThat(posting.title()).isEqualTo("Engineer");
    assertThat(posting.department()).isNull();
    assertThat(posting.locations()).isEmpty();
    assertThat(posting.remote()).isEqualTo(RemoteType.UNKNOWN);
    assertThat(posting.descriptionText()).isEmpty();
    assertThat(posting.platform()).isEqualTo(Platform.GREENHOUSE);
    assertThat(posting.externalId()).isEqualTo("9");

    assertThatThrownBy(() -> Posting.builder(TestPostings.ACME.keyFor("9")).build())
        .hasMessageContaining("has no title");
  }

  @Test
  void retentionPolicyRequiresPositiveDurations() {
    assertThat(RetentionPolicy.defaults().deliveredOutbox()).isEqualTo(Duration.ofDays(14));
    assertThatThrownBy(
            () -> new RetentionPolicy(Duration.ZERO, Duration.ofDays(1), Duration.ofDays(1)))
        .hasMessageContaining("closedPostings");
  }

  @Test
  void onlyFailedRunsExitNonZero() {
    assertThat(RunStatus.FAILED.exitCode()).isEqualTo(1);
    assertThat(RunStatus.PARTIAL.exitCode()).isZero();
    assertThat(RunStatus.SKIPPED.exitCode()).isZero();
  }
}
