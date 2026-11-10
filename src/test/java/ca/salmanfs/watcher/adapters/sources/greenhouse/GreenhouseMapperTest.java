package ca.salmanfs.watcher.adapters.sources.greenhouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.adapters.Fixtures;
import ca.salmanfs.watcher.adapters.sources.greenhouse.GreenhouseDtos.Board;
import ca.salmanfs.watcher.adapters.sources.support.BoardJson;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.RemoteType;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class GreenhouseMapperTest {

  private static final CompanyBoard BOARD = CompanyBoard.of(Platform.GREENHOUSE, "examplecorp");

  private static List<Posting> map(String fixture) {
    Board board = BoardJson.parse(Fixtures.read(fixture), new TypeReference<Board>() {}, "test");
    return board.jobs().stream().map(job -> GreenhouseMapper.toPosting(BOARD, job)).toList();
  }

  @Test
  void mapsLiveFixture() {
    List<Posting> postings = map("greenhouse/board.json");

    assertThat(postings).hasSize(4);
    Posting first = postings.getFirst();
    assertThat(first.key().value()).isEqualTo("greenhouse:examplecorp:4000001");
    assertThat(first.company()).isEqualTo("Example Corp");
    assertThat(first.title()).isEqualTo("Business Development Representative, German Speaking");
    assertThat(first.locations())
        .containsExactly("Remote Ireland", "Remote, Spain", "Remote, United Kingdom");
    assertThat(first.remote()).isEqualTo(RemoteType.REMOTE);
    assertThat(first.department()).isEqualTo("Sales Development");
    assertThat(first.employmentType()).isNull();
    assertThat(first.compensation()).isNull();
    assertThat(first.url())
        .isEqualTo("https://job-boards.greenhouse.io/examplecorp/jobs/4000001")
        .isEqualTo(first.applyUrl());
    assertThat(first.publishedAt()).isEqualTo(Instant.parse("2026-10-07T17:32:58Z"));
    assertThat(first.updatedAt()).isNotNull();
    // The escaped HTML is unescaped and reduced to text.
    assertThat(first.descriptionText())
        .startsWith("Example Corp is the")
        .doesNotContain("&lt;", "<div", "&quot;");
  }

  @Test
  void mapsEdgeCases() {
    List<Posting> postings = map("greenhouse/edge-cases.json");

    Posting noLocation = postings.get(0);
    assertThat(noLocation.locations()).isEmpty();
    assertThat(noLocation.remote()).isEqualTo(RemoteType.UNKNOWN);
    assertThat(noLocation.company()).isEqualTo("examplecorp");
    assertThat(noLocation.department()).isNull();
    assertThat(noLocation.publishedAt()).isNull();
    assertThat(noLocation.title()).isEqualTo("R&D Engineer — Platform");
    assertThat(noLocation.descriptionText())
        .isEqualTo("Tom & Jerry's team\n\n- Java\n- Kafka")
        .doesNotContain("alert");

    Posting hybrid = postings.get(1);
    assertThat(hybrid.locations()).containsExactly("Hybrid - Vancouver", "Hybrid - Toronto");
    assertThat(hybrid.remote()).isEqualTo(RemoteType.HYBRID);
    assertThat(hybrid.descriptionText()).isEmpty();

    Posting mixed = postings.get(2);
    assertThat(mixed.remote()).isEqualTo(RemoteType.UNKNOWN);
    assertThat(mixed.department()).isNull();
  }

  @Test
  void rejectsJobWithoutId() {
    GreenhouseDtos.Job job =
        new GreenhouseDtos.Job(null, "Title", null, null, null, null, null, null, null, null);
    assertThatThrownBy(() -> GreenhouseMapper.toPosting(BOARD, job))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
