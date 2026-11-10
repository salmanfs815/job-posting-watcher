package ca.salmanfs.watcher.adapters.sources.lever;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.adapters.Fixtures;
import ca.salmanfs.watcher.adapters.sources.lever.LeverDtos.LeverPosting;
import ca.salmanfs.watcher.adapters.sources.support.BoardJson;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.Region;
import ca.salmanfs.watcher.domain.RemoteType;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LeverMapperTest {

  private static final CompanyBoard BOARD =
      new CompanyBoard(Platform.LEVER, "examplelabs", Region.GLOBAL, "Example Labs");

  private static List<Posting> map(String fixture) {
    List<LeverPosting> items =
        BoardJson.parse(Fixtures.read(fixture), new TypeReference<List<LeverPosting>>() {}, "t");
    return items.stream().map(item -> LeverMapper.toPosting(BOARD, item)).toList();
  }

  @Test
  void mapsLiveFixture() {
    List<Posting> postings = map("lever/postings.json");

    assertThat(postings).hasSize(4);
    Posting first = postings.getFirst();
    assertThat(first.key().value())
        .isEqualTo("lever:examplelabs:5eed0000-0000-4000-8000-000000000001");
    assertThat(first.company()).isEqualTo("Example Labs");
    assertThat(first.title()).isEqualTo("Android Engineer III");
    assertThat(first.locations()).containsExactly("New York, New York");
    assertThat(first.remote()).isEqualTo(RemoteType.HYBRID);
    assertThat(first.department()).isEqualTo("Example Labs");
    assertThat(first.employmentType()).isEqualTo("Full-time");
    assertThat(first.compensation().min()).isEqualByComparingTo("150000");
    assertThat(first.compensation().max()).isEqualByComparingTo("180000");
    assertThat(first.compensation().currency()).isEqualTo("USD");
    assertThat(first.compensation().interval()).isEqualTo("year");
    assertThat(first.publishedAt()).isEqualTo(Instant.ofEpochMilli(1787338912631L));
    assertThat(first.updatedAt()).isNull();
    assertThat(first.url()).endsWith("/5eed0000-0000-4000-8000-000000000001");
    assertThat(first.applyUrl()).endsWith("/apply");
    assertThat(first.descriptionText())
        .contains("Responsibilities\n- ", "As a member of our team")
        .doesNotContain("<li>");

    assertThat(postings.get(1).compensation().interval()).isEqualTo("hour");
    assertThat(postings.get(2).compensation()).isNull();
    assertThat(postings.get(3).employmentType()).isNull();
  }

  @Test
  void mapsEdgeCases() {
    List<Posting> postings = map("lever/edge-cases.json");

    Posting partial = postings.get(0);
    assertThat(partial.locations()).containsExactly("Remote - Canada");
    assertThat(partial.department()).isEqualTo("Platform");
    assertThat(partial.remote()).isEqualTo(RemoteType.REMOTE);
    assertThat(partial.compensation()).as("range without amounts").isNull();
    assertThat(partial.descriptionText()).isEqualTo("Run our platform.");

    Posting bare = postings.get(1);
    assertThat(bare.locations()).isEmpty();
    assertThat(bare.department()).isNull();
    assertThat(bare.remote()).isEqualTo(RemoteType.UNKNOWN);
    assertThat(bare.publishedAt()).isNull();
    assertThat(bare.descriptionText()).isEqualTo("Pipelines.");
  }

  @ParameterizedTest
  @CsvSource(
      value = {"per-year-salary, year", "per-hour-wage, hour", "monthly, monthly", "NULL, NULL"},
      nullValues = "NULL")
  void normalizesInterval(String lever, String expected) {
    assertThat(LeverMapper.interval(lever)).isEqualTo(expected);
  }

  @Test
  void rejectsPostingWithoutId() {
    LeverPosting posting =
        new LeverPosting(
            " ", "T", null, null, null, null, null, null, null, null, null, null, null);
    assertThatThrownBy(() -> LeverMapper.toPosting(BOARD, posting))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
