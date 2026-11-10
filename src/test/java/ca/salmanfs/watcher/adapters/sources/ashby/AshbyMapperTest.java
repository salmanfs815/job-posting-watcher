package ca.salmanfs.watcher.adapters.sources.ashby;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.adapters.Fixtures;
import ca.salmanfs.watcher.adapters.sources.ashby.AshbyDtos.Board;
import ca.salmanfs.watcher.adapters.sources.ashby.AshbyDtos.Job;
import ca.salmanfs.watcher.adapters.sources.support.BoardJson;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.RemoteType;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AshbyMapperTest {

  private static final CompanyBoard BOARD = CompanyBoard.of(Platform.ASHBY, "examplestartup");

  private static List<Job> jobs(String fixture) {
    return BoardJson.parse(Fixtures.read(fixture), new TypeReference<Board>() {}, "t").jobs();
  }

  @Test
  void mapsLiveFixture() {
    List<Posting> postings =
        jobs("ashby/board.json").stream().map(job -> AshbyMapper.toPosting(BOARD, job)).toList();

    assertThat(postings).hasSize(4);
    Posting first = postings.getFirst();
    assertThat(first.key().value())
        .isEqualTo("ashby:examplestartup:a5b00000-0000-4000-8000-000000000001");
    assertThat(first.company()).isEqualTo("examplestartup");
    assertThat(first.title()).isEqualTo("Engineering Manager - Canada");
    assertThat(first.locations())
        .containsExactly("Remote - Canada", "Calgary", "Vancouver", "Toronto");
    assertThat(first.remote()).isEqualTo(RemoteType.REMOTE);
    assertThat(first.department()).isEqualTo("Engineering");
    assertThat(first.employmentType()).isEqualTo("FullTime");
    assertThat(first.compensation().min()).isEqualByComparingTo("250000");
    assertThat(first.compensation().max()).isEqualByComparingTo("370000");
    assertThat(first.compensation().currency()).isEqualTo("CAD");
    assertThat(first.compensation().interval()).isEqualTo("year");
    assertThat(first.publishedAt()).isEqualTo(Instant.parse("2025-11-13T23:05:17.459Z"));
    assertThat(first.applyUrl()).endsWith("/application");
    assertThat(first.descriptionText()).isNotBlank();
    assertThat(postings.get(1).locations()).containsExactly("Remote - European Union");
  }

  @Test
  void mapsEdgeCases() {
    List<Job> jobs = jobs("ashby/edge-cases.json");

    assertThat(AshbyMapper.isListed(jobs.get(0))).isFalse();
    assertThat(AshbyMapper.isListed(jobs.get(2))).as("missing flag means listed").isTrue();

    Posting hidden = AshbyMapper.toPosting(BOARD, jobs.get(1));
    assertThat(hidden.compensation()).as("employer hides pay").isNull();
    assertThat(hidden.remote()).isEqualTo(RemoteType.HYBRID);
    assertThat(hidden.department()).isEqualTo("Integrations");
    assertThat(hidden.locations()).containsExactly("Toronto");
    assertThat(hidden.descriptionText()).isEqualTo("Connect systems & partners.");

    Posting remote = AshbyMapper.toPosting(BOARD, jobs.get(2));
    assertThat(remote.remote()).as("falls back to isRemote").isEqualTo(RemoteType.REMOTE);
    assertThat(remote.compensation().min()).isEqualByComparingTo("40");
    assertThat(remote.compensation().max()).isNull();
    assertThat(remote.compensation().interval()).isEqualTo("hour");
    assertThat(remote.department()).isNull();
  }

  @ParameterizedTest
  @CsvSource(
      value = {"1 YEAR, year", "1 HOUR, hour", "NONE, NULL", "2 WEEK, 2 week", "NULL, NULL"},
      nullValues = "NULL")
  void normalizesInterval(String ashby, String expected) {
    assertThat(AshbyMapper.interval(ashby)).isEqualTo(expected);
  }

  @Test
  void rejectsJobWithoutId() {
    Job job =
        new Job(
            null, "T", null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null);
    assertThatThrownBy(() -> AshbyMapper.toPosting(BOARD, job))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
