package ca.salmanfs.watcher.adapters.sources.lever;

import ca.salmanfs.watcher.adapters.sources.lever.LeverDtos.LeverPosting;
import ca.salmanfs.watcher.adapters.sources.support.BoardHttpClient;
import ca.salmanfs.watcher.adapters.sources.support.BoardJson;
import ca.salmanfs.watcher.application.port.CompanyBoardClient;
import ca.salmanfs.watcher.application.port.FetchResult;
import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.Region;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.type.TypeReference;

/**
 * Reads a Lever board: {@code GET /v0/postings/{company}?mode=json&skip=..&limit=..}.
 *
 * <p>The listing is paged. Pages are read one after another until a short page signals the end; the
 * fetch only counts as complete when every page was read and mapped. A failing page fails the whole
 * fetch, because a partial listing must never drive closure detection.
 */
public final class LeverBoardClient implements CompanyBoardClient {

  private static final Logger log = LoggerFactory.getLogger(LeverBoardClient.class);

  private final BoardHttpClient http;
  private final String globalBaseUrl;
  private final String euBaseUrl;
  private final int pageSize;
  private final int maxPages;

  public LeverBoardClient(
      BoardHttpClient http, String globalBaseUrl, String euBaseUrl, int pageSize, int maxPages) {
    this.http = http;
    this.globalBaseUrl = globalBaseUrl;
    this.euBaseUrl = euBaseUrl;
    this.pageSize = pageSize;
    this.maxPages = maxPages;
  }

  @Override
  public Platform platform() {
    return Platform.LEVER;
  }

  @Override
  public FetchResult fetch(CompanyBoard board, Validators previous) {
    String baseUrl = board.region() == Region.EU ? euBaseUrl : globalBaseUrl;
    List<Posting> postings = new ArrayList<>();
    int unmapped = 0;
    boolean reachedEnd = false;

    for (int page = 0; page < maxPages && !reachedEnd; page++) {
      URI uri =
          UriComponentsBuilder.fromUriString(baseUrl)
              .path("/v0/postings/{company}")
              .queryParam("mode", "json")
              .queryParam("skip", page * pageSize)
              .queryParam("limit", pageSize)
              .build(board.token());
      List<LeverPosting> items =
          BoardJson.parse(
              http.get(uri).body(),
              new TypeReference<List<LeverPosting>>() {},
              "Lever board " + board.token());
      for (LeverPosting item : items) {
        try {
          postings.add(LeverMapper.toPosting(board, item));
        } catch (IllegalArgumentException | NullPointerException e) {
          unmapped++;
          log.warn("Skipping a Lever posting of {}: {}", board.targetKey(), e.getMessage());
        }
      }
      reachedEnd = items.size() < pageSize;
    }

    if (!reachedEnd) {
      log.warn(
          "Lever board {} has more than {} pages of {}; treating the fetch as incomplete",
          board.targetKey(),
          maxPages,
          pageSize);
    }
    // No conditional requests: an ETag would cover one page, not the board.
    return new FetchResult(postings, reachedEnd && unmapped == 0, Validators.NONE);
  }
}
