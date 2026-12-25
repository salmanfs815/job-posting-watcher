package ca.salmanfs.watcher.adapters.sources.ashby;

import ca.salmanfs.watcher.adapters.sources.ashby.AshbyDtos.Board;
import ca.salmanfs.watcher.adapters.sources.ashby.AshbyDtos.Job;
import ca.salmanfs.watcher.adapters.sources.support.BoardHttpClient;
import ca.salmanfs.watcher.adapters.sources.support.BoardJson;
import ca.salmanfs.watcher.application.port.BoardFetchException;
import ca.salmanfs.watcher.application.port.CompanyBoardClient;
import ca.salmanfs.watcher.application.port.FetchResult;
import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Posting;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.type.TypeReference;

/**
 * Reads an Ashby job board: {@code GET /posting-api/job-board/{name}?includeCompensation=true}. The
 * response holds the whole board. Unlisted jobs are left out, so a job that becomes unlisted is
 * treated like one that was taken down.
 */
public final class AshbyBoardClient implements CompanyBoardClient {

  private static final Logger log = LoggerFactory.getLogger(AshbyBoardClient.class);

  private final BoardHttpClient http;
  private final String baseUrl;

  public AshbyBoardClient(BoardHttpClient http, String baseUrl) {
    this.http = http;
    this.baseUrl = baseUrl;
  }

  @Override
  public Platform platform() {
    return Platform.ASHBY;
  }

  @Override
  public FetchResult fetch(CompanyBoard board, Validators previous) {
    URI uri =
        UriComponentsBuilder.fromUriString(baseUrl)
            .path("/posting-api/job-board/{name}")
            .queryParam("includeCompensation", "true")
            .build(board.token());
    BoardHttpClient.Response response = http.get(uri, previous);
    if (response.notModified()) {
      return FetchResult.unchanged();
    }
    Board parsed =
        BoardJson.parse(
            response.body(), new TypeReference<Board>() {}, "Ashby board " + board.token());
    if (parsed.jobs() == null) {
      throw new BoardFetchException("Ashby board " + board.token() + " returned no 'jobs' array");
    }

    List<Posting> postings = new ArrayList<>();
    int unmapped = 0;
    for (Job job : parsed.jobs()) {
      if (!AshbyMapper.isListed(job)) {
        continue;
      }
      try {
        postings.add(AshbyMapper.toPosting(board, job));
      } catch (IllegalArgumentException e) {
        unmapped++;
        log.warn("Skipping an Ashby job of {}: {}", board.targetKey(), e.getMessage());
      }
    }
    return new FetchResult(postings, unmapped == 0, response.validators());
  }
}
