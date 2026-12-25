package ca.salmanfs.watcher.adapters.sources;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.adapters.Fixtures;
import ca.salmanfs.watcher.adapters.sources.ashby.AshbyBoardClient;
import ca.salmanfs.watcher.adapters.sources.greenhouse.GreenhouseBoardClient;
import ca.salmanfs.watcher.adapters.sources.lever.LeverBoardClient;
import ca.salmanfs.watcher.adapters.sources.support.BoardHttpClient;
import ca.salmanfs.watcher.adapters.sources.support.HttpSettings;
import ca.salmanfs.watcher.application.port.BoardFetchException;
import ca.salmanfs.watcher.application.port.FetchResult;
import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Region;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Each source against a WireMock server: success, throttling, errors, timeouts, bad bodies. */
class BoardClientsIT {

  private static final String UA =
      "job-posting-watcher/test (+https://github.com/salmanfs815/job-posting-watcher)";
  private static final CompanyBoard GREENHOUSE =
      CompanyBoard.of(Platform.GREENHOUSE, "examplecorp");
  private static final String GH_PATH = "/v1/boards/examplecorp/jobs";

  @RegisterExtension
  static WireMockExtension wm =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  private static HttpSettings settings(int maxAttempts, int breakerMinimumCalls) {
    return new HttpSettings(
        UA,
        Duration.ofSeconds(2),
        Duration.ofMillis(500),
        maxAttempts,
        Duration.ofMillis(10),
        Duration.ofMillis(50),
        Duration.ofSeconds(5),
        Duration.ofMillis(1),
        50f,
        breakerMinimumCalls,
        breakerMinimumCalls,
        Duration.ofMinutes(1));
  }

  private final BoardHttpClient http = new BoardHttpClient(settings(3, 100));

  private GreenhouseBoardClient greenhouse(BoardHttpClient client) {
    return new GreenhouseBoardClient(client, wm.baseUrl());
  }

  @Test
  void greenhouseSuccessSendsAnHonestUserAgent() {
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH))
            .withQueryParam("content", equalTo("true"))
            .willReturn(
                okJson(Fixtures.read("greenhouse/board.json")).withHeader("ETag", "W/\"v1\"")));

    FetchResult result = greenhouse(http).fetch(GREENHOUSE);

    assertThat(result.complete()).isTrue();
    assertThat(result.postings()).hasSize(4);
    // The client asks for gzip; servers may mark the ETag of the compressed variant (WireMock's
    // Jetty appends "--gzip"). It is stored exactly as sent, as conditional requests require.
    assertThat(result.validators().etag()).startsWith("W/\"v1");
    wm.verify(
        getRequestedFor(urlPathEqualTo(GH_PATH))
            .withHeader("User-Agent", equalTo(UA))
            .withHeader("Accept", equalTo("application/json"))
            .withHeader("Accept-Encoding", containing("gzip")));
  }

  @Test
  void sendsValidatorsBackAndReportsNotModified() {
    Validators previous = new Validators("W/\"v1\"", "Mon, 21 Dec 2026 10:00:00 GMT");
    for (String path : List.of(GH_PATH, "/posting-api/job-board/examplestartup")) {
      wm.stubFor(
          get(urlPathEqualTo(path))
              .withHeader("If-None-Match", equalTo("W/\"v1\""))
              .withHeader("If-Modified-Since", equalTo("Mon, 21 Dec 2026 10:00:00 GMT"))
              .willReturn(aResponse().withStatus(304)));
    }

    assertThat(greenhouse(http).fetch(GREENHOUSE, previous).notModified()).isTrue();
    assertThat(
            new AshbyBoardClient(http, wm.baseUrl())
                .fetch(CompanyBoard.of(Platform.ASHBY, "examplestartup"), previous)
                .notModified())
        .isTrue();
  }

  @Test
  void unrequestedNotModifiedIsAFailure() {
    wm.stubFor(get(urlPathEqualTo(GH_PATH)).willReturn(aResponse().withStatus(304)));

    assertThatThrownBy(() -> greenhouse(http).fetch(GREENHOUSE)).hasMessageContaining("HTTP 304");
  }

  @Test
  void oneDeadBoardDoesNotOpenTheBreakerForItsHost() {
    BoardHttpClient defaults = new BoardHttpClient(settings(4, 10));
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH)).willReturn(okJson(Fixtures.read("greenhouse/board.json"))));
    wm.stubFor(get(urlPathEqualTo("/v1/boards/dead/jobs")).willReturn(aResponse().withStatus(500)));
    greenhouse(defaults).fetch(GREENHOUSE);

    assertThatThrownBy(
            () -> greenhouse(defaults).fetch(CompanyBoard.of(Platform.GREENHOUSE, "dead")))
        .hasMessageContaining("HTTP 500");

    for (int i = 0; i < 6; i++) {
      assertThat(greenhouse(defaults).fetch(GREENHOUSE).postings()).hasSize(4);
    }
  }

  @Test
  void honoursRetryAfterOn429ThenSucceeds() {
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH))
            .inScenario("throttle")
            .whenScenarioStateIs(STARTED)
            .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
            .willSetStateTo("ok"));
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH))
            .inScenario("throttle")
            .whenScenarioStateIs("ok")
            .willReturn(okJson(Fixtures.read("greenhouse/board.json"))));

    long start = System.nanoTime();
    FetchResult result = greenhouse(http).fetch(GREENHOUSE);

    assertThat(result.postings()).hasSize(4);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofMillis(950));
    wm.verify(2, getRequestedFor(urlPathEqualTo(GH_PATH)));
  }

  @Test
  void retryAfterBeyondTheLimitFailsTheTargetWithoutWaiting() {
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH))
            .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));

    assertThatThrownBy(() -> greenhouse(http).fetch(GREENHOUSE))
        .isInstanceOf(BoardFetchException.class)
        .hasMessageContaining("Retry-After of 3600s");
    wm.verify(1, getRequestedFor(urlPathEqualTo(GH_PATH)));
  }

  @Test
  void serverErrorsAreRetriedThenFail() {
    wm.stubFor(get(urlPathEqualTo(GH_PATH)).willReturn(aResponse().withStatus(500)));

    assertThatThrownBy(() -> greenhouse(http).fetch(GREENHOUSE))
        .isInstanceOf(BoardFetchException.class)
        .hasMessageContaining("failed after 3 attempt(s): HTTP 500");
    wm.verify(3, getRequestedFor(urlPathEqualTo(GH_PATH)));
  }

  @Test
  void timeoutsAreRetriedThenFail() {
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH)).willReturn(okJson("{\"jobs\":[]}").withFixedDelay(1_500)));

    assertThatThrownBy(() -> greenhouse(http).fetch(GREENHOUSE))
        .isInstanceOf(BoardFetchException.class)
        .hasMessageContaining("failed after 3 attempt(s)");
  }

  @Test
  void unknownBoardIsNotRetried() {
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH))
            .willReturn(
                aResponse()
                    .withStatus(404)
                    .withBody("{\"status\":404,\"error\":\"Job not found\"}")));

    assertThatThrownBy(() -> greenhouse(http).fetch(GREENHOUSE)).hasMessageContaining("HTTP 404");
    wm.verify(1, getRequestedFor(urlPathEqualTo(GH_PATH)));
  }

  @Test
  void malformedJsonFailsTheFetch() {
    wm.stubFor(get(urlPathEqualTo(GH_PATH)).willReturn(okJson("{\"jobs\": [ {\"id\": ")));

    assertThatThrownBy(() -> greenhouse(http).fetch(GREENHOUSE))
        .isInstanceOf(BoardFetchException.class)
        .hasMessageContaining("does not understand");
  }

  @Test
  void unexpectedShapeFailsTheFetch() {
    wm.stubFor(get(urlPathEqualTo(GH_PATH)).willReturn(okJson("{\"postings\": []}")));

    assertThatThrownBy(() -> greenhouse(http).fetch(GREENHOUSE))
        .hasMessageContaining("returned no 'jobs' array");
  }

  @Test
  void emptyBoardIsACompleteFetch() {
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH)).willReturn(okJson("{\"jobs\":[],\"meta\":{\"total\":0}}")));

    FetchResult result = greenhouse(http).fetch(GREENHOUSE);

    assertThat(result.postings()).isEmpty();
    assertThat(result.complete()).as("an empty board legitimately closes everything").isTrue();
  }

  @Test
  void totalMismatchMakesTheFetchIncomplete() {
    wm.stubFor(
        get(urlPathEqualTo(GH_PATH)).willReturn(okJson("{\"jobs\":[],\"meta\":{\"total\":5}}")));

    assertThat(greenhouse(http).fetch(GREENHOUSE).complete()).isFalse();
  }

  @Test
  void circuitBreakerOpensAndStopsCallingTheHost() {
    BoardHttpClient fragile = new BoardHttpClient(settings(1, 2));
    wm.stubFor(get(urlPathEqualTo(GH_PATH)).willReturn(aResponse().withStatus(503)));
    GreenhouseBoardClient client = greenhouse(fragile);

    assertThatThrownBy(() -> client.fetch(GREENHOUSE)).hasMessageContaining("HTTP 503");
    assertThatThrownBy(() -> client.fetch(GREENHOUSE)).hasMessageContaining("HTTP 503");
    assertThat(fragile.breakerState("localhost:" + wm.getPort()))
        .isEqualTo(CircuitBreaker.State.OPEN);

    assertThatThrownBy(() -> client.fetch(GREENHOUSE))
        .hasMessageContaining("Circuit breaker for localhost:" + wm.getPort() + " is open");
    wm.verify(2, getRequestedFor(urlPathEqualTo(GH_PATH)));
  }

  @Test
  void leverReadsEveryPageAndUsesTheEuHostForEuBoards() {
    String all = Fixtures.read("lever/postings.json");
    // Split the four-posting fixture into pages of two.
    int secondStart = indexOfNthObject(all, 2);
    String page1 = all.substring(0, secondStart).replaceAll(",\\s*$", "") + "]";
    String page2 = "[" + all.substring(secondStart);
    String base = "/eu/v0/postings/examplelabs";
    wm.stubFor(
        get(urlPathEqualTo(base)).withQueryParam("skip", equalTo("0")).willReturn(okJson(page1)));
    wm.stubFor(
        get(urlPathEqualTo(base)).withQueryParam("skip", equalTo("2")).willReturn(okJson(page2)));
    wm.stubFor(
        get(urlPathEqualTo(base)).withQueryParam("skip", equalTo("4")).willReturn(okJson("[]")));

    LeverBoardClient lever =
        new LeverBoardClient(http, wm.baseUrl() + "/global", wm.baseUrl() + "/eu", 2, 10);
    FetchResult result =
        lever.fetch(new CompanyBoard(Platform.LEVER, "examplelabs", Region.EU, "Example Labs"));

    assertThat(result.postings()).hasSize(4);
    assertThat(result.complete()).isTrue();
    wm.verify(3, getRequestedFor(urlPathEqualTo(base)).withQueryParam("mode", equalTo("json")));
  }

  @Test
  void leverBoardLargerThanThePageBudgetIsIncomplete() {
    wm.stubFor(
        get(urlPathEqualTo("/v0/postings/examplelabs"))
            .willReturn(okJson(Fixtures.read("lever/postings.json"))));

    FetchResult result =
        new LeverBoardClient(http, wm.baseUrl(), wm.baseUrl(), 4, 1)
            .fetch(CompanyBoard.of(Platform.LEVER, "examplelabs"));

    assertThat(result.complete()).isFalse();
  }

  @Test
  void ashbyRequestsCompensationAndSkipsUnlistedJobs() {
    wm.stubFor(
        get(urlPathEqualTo("/posting-api/job-board/examplestartup"))
            .withQueryParam("includeCompensation", equalTo("true"))
            .willReturn(okJson(Fixtures.read("ashby/edge-cases.json"))));

    FetchResult result =
        new AshbyBoardClient(http, wm.baseUrl())
            .fetch(CompanyBoard.of(Platform.ASHBY, "examplestartup"));

    assertThat(result.complete()).isTrue();
    assertThat(result.postings())
        .extracting(posting -> posting.title())
        .containsExactly("Hybrid Integration Engineer", "Remote Support Engineer");
  }

  /** Index of the n-th top-level object in a JSON array (0-based), by brace depth. */
  private static int indexOfNthObject(String json, int n) {
    int depth = 0;
    int seen = -1;
    boolean inString = false;
    for (int i = 0; i < json.length(); i++) {
      char c = json.charAt(i);
      if (c == '"' && json.charAt(i - 1) != '\\') {
        inString = !inString;
      }
      if (inString) {
        continue;
      }
      if (c == '{') {
        if (depth == 1 && ++seen == n) {
          return i;
        }
        depth++;
      } else if (c == '}') {
        depth--;
      } else if (c == '[' && depth == 0) {
        depth = 1;
      }
    }
    throw new IllegalArgumentException("Not enough objects");
  }
}
