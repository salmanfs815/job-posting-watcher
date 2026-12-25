package ca.salmanfs.watcher.adapters.sources.greenhouse;

import ca.salmanfs.watcher.adapters.sources.greenhouse.GreenhouseDtos.Board;
import ca.salmanfs.watcher.adapters.sources.greenhouse.GreenhouseDtos.Job;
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
 * Reads a Greenhouse job board: {@code GET /v1/boards/{token}/jobs?content=true}. The response
 * holds the whole board; there is no pagination.
 */
public final class GreenhouseBoardClient implements CompanyBoardClient {

  private static final Logger log = LoggerFactory.getLogger(GreenhouseBoardClient.class);

  private final BoardHttpClient http;
  private final String baseUrl;

  public GreenhouseBoardClient(BoardHttpClient http, String baseUrl) {
    this.http = http;
    this.baseUrl = baseUrl;
  }

  @Override
  public Platform platform() {
    return Platform.GREENHOUSE;
  }

  @Override
  public FetchResult fetch(CompanyBoard board, Validators previous) {
    URI uri =
        UriComponentsBuilder.fromUriString(baseUrl)
            .path("/v1/boards/{token}/jobs")
            .queryParam("content", "true")
            .build(board.token());
    BoardHttpClient.Response response = http.get(uri, previous);
    if (response.notModified()) {
      return FetchResult.unchanged();
    }
    Board parsed =
        BoardJson.parse(
            response.body(), new TypeReference<Board>() {}, "Greenhouse board " + board.token());
    if (parsed.jobs() == null) {
      throw new BoardFetchException(
          "Greenhouse board " + board.token() + " returned no 'jobs' array");
    }

    List<Posting> postings = new ArrayList<>();
    int unmapped = 0;
    for (Job job : parsed.jobs()) {
      try {
        postings.add(GreenhouseMapper.toPosting(board, job));
      } catch (IllegalArgumentException e) {
        unmapped++;
        log.warn("Skipping a Greenhouse job of {}: {}", board.targetKey(), e.getMessage());
      }
    }
    boolean totalMatches =
        parsed.meta() == null
            || parsed.meta().total() == null
            || parsed.meta().total() == parsed.jobs().size();
    return new FetchResult(postings, unmapped == 0 && totalMatches, response.validators());
  }
}
