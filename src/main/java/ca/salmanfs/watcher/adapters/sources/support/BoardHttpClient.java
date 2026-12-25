package ca.salmanfs.watcher.adapters.sources.support;

import ca.salmanfs.watcher.application.port.BoardFetchException;
import ca.salmanfs.watcher.application.port.Validators;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * The one way board clients talk to a job-board API. It makes every request polite and resilient:
 *
 * <ul>
 *   <li>an honest {@code User-Agent}; no browser impersonation, proxies or cookies
 *   <li>a rate limiter per host, so requests to one host are spaced out and never parallel
 *   <li>retries with exponential backoff and jitter for timeouts, connection errors, 5xx and 429,
 *       waiting at least as long as a {@code Retry-After} header asks
 *   <li>a circuit breaker per host, so a host that keeps failing is left alone for a while
 * </ul>
 *
 * Order of decoration, outermost first: retry, circuit breaker, rate limiter, HTTP call. Each retry
 * attempt therefore passes the breaker and the limiter again.
 */
public final class BoardHttpClient {

  private static final Logger log = LoggerFactory.getLogger(BoardHttpClient.class);

  /**
   * A successful response: a body with the caching headers the API sent, if any, or "not modified",
   * which has no body.
   */
  public record Response(String body, Validators validators, boolean notModified) {}

  private final HttpSettings settings;
  private final RestClient restClient;
  private final Retry retry;
  private final Map<String, CircuitBreaker> breakers = new ConcurrentHashMap<>();
  private final Map<String, RateLimiter> limiters = new ConcurrentHashMap<>();

  public BoardHttpClient(HttpSettings settings) {
    this.settings = settings;
    HttpClient httpClient =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(settings.connectTimeout())
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
    requestFactory.setReadTimeout(settings.readTimeout());
    this.restClient =
        RestClient.builder()
            .requestFactory(requestFactory)
            .defaultHeader(HttpHeaders.USER_AGENT, settings.userAgent())
            .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
            .build();
    this.retry = Retry.of("board-http", retryConfig(settings));
    this.retry
        .getEventPublisher()
        .onRetry(event ->
            log.warn(
                "Retrying board request (attempt {} failed, waiting {}): {}",
                event.getNumberOfRetryAttempts(),
                event.getWaitInterval(),
                event.getLastThrowable() == null
                    ? "unknown error"
                    : event.getLastThrowable().getMessage()));
  }

  /**
   * Performs a GET and returns the body of a 2xx response. With validators the request is
   * conditional, and the API may answer 304 instead.
   *
   * @throws BoardFetchException when the request ultimately fails
   */
  public Response get(URI uri, Validators previous) {
    String host = uri.getPort() > 0 ? uri.getHost() + ":" + uri.getPort() : uri.getHost();
    CircuitBreaker breaker = breakers.computeIfAbsent(host, this::newBreaker);
    RateLimiter limiter = limiters.computeIfAbsent(host, this::newLimiter);

    Supplier<Response> call = () -> execute(uri, previous);
    Supplier<Response> guarded =
        Retry.decorateSupplier(
            retry,
            CircuitBreaker.decorateSupplier(breaker, RateLimiter.decorateSupplier(limiter, call)));
    try {
      return guarded.get();
    } catch (CallNotPermittedException e) {
      throw new BoardFetchException(
          "Circuit breaker for " + host + " is open after repeated failures; not calling it", e);
    } catch (RequestNotPermitted e) {
      throw new BoardFetchException("Timed out waiting for the rate limiter of " + host, e);
    } catch (TransientHttpException e) {
      throw new BoardFetchException(
          "GET "
              + uri
              + " failed after "
              + settings.maxAttempts()
              + " attempt(s): "
              + e.getMessage(),
          e);
    } catch (PermanentHttpException e) {
      throw new BoardFetchException("GET " + uri + " failed: " + e.getMessage(), e);
    }
  }

  /** The breaker state for a host, for tests and diagnostics. */
  public CircuitBreaker.State breakerState(String host) {
    CircuitBreaker breaker = breakers.get(host);
    return breaker == null ? CircuitBreaker.State.CLOSED : breaker.getState();
  }

  /** Performs an unconditional GET. */
  public Response get(URI uri) {
    return get(uri, Validators.NONE);
  }

  private Response execute(URI uri, Validators previous) {
    try {
      return restClient
          .get()
          .uri(uri)
          .headers(headers -> {
            if (previous.etag() != null) {
              headers.set(HttpHeaders.IF_NONE_MATCH, previous.etag());
            }
            if (previous.lastModified() != null) {
              headers.set(HttpHeaders.IF_MODIFIED_SINCE, previous.lastModified());
            }
          })
          .exchange((request, response) -> {
            int status = response.getStatusCode().value();
            if (status == 429 || status >= 500) {
              Duration retryAfter = parseRetryAfter(response.getHeaders());
              if (retryAfter != null && retryAfter.compareTo(settings.maxRetryAfter()) > 0) {
                throw new PermanentHttpException(
                    "HTTP "
                        + status
                        + " with Retry-After of "
                        + retryAfter.toSeconds()
                        + "s, longer than this run will wait");
              }
              throw new TransientHttpException("HTTP " + status, retryAfter);
            }
            // A 304 nobody asked for is a broken response, not "nothing changed".
            if (status == 304 && !previous.equals(Validators.NONE)) {
              return new Response(null, Validators.NONE, true);
            }
            if (status < 200 || status >= 300) {
              throw new PermanentHttpException("HTTP " + status);
            }
            String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
            return new Response(
                body,
                new Validators(
                    response.getHeaders().getFirst(HttpHeaders.ETAG),
                    response.getHeaders().getFirst(HttpHeaders.LAST_MODIFIED)),
                false);
          });
    } catch (ResourceAccessException e) {
      // Connect failures, read timeouts and dropped connections.
      Throwable cause = e.getCause() == null ? e : e.getCause();
      String detail = cause.getMessage() == null ? "" : ": " + cause.getMessage();
      throw new TransientHttpException(cause.getClass().getSimpleName() + detail, null);
    }
  }

  /**
   * Parses {@code Retry-After} given as seconds or as an HTTP date; null when absent or invalid.
   */
  static Duration parseRetryAfter(HttpHeaders headers) {
    String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return Duration.ofSeconds(Math.max(0, Long.parseLong(value.trim())));
    } catch (NumberFormatException notSeconds) {
      try {
        Instant until =
            ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        Duration wait = Duration.between(Instant.now(), until);
        return wait.isNegative() ? Duration.ZERO : wait;
      } catch (DateTimeParseException notADate) {
        return null;
      }
    }
  }

  private static RetryConfig retryConfig(HttpSettings settings) {
    IntervalFunction backoff =
        IntervalFunction.ofExponentialRandomBackoff(
            settings.retryBaseDelay(), 2.0, 0.5, settings.retryMaxDelay());
    return RetryConfig.custom()
        .maxAttempts(settings.maxAttempts())
        .retryOnException(error -> error instanceof TransientHttpException)
        .intervalBiFunction((attempt, outcome) -> {
          long wait = backoff.apply(attempt);
          if (outcome.isLeft()
              && outcome.getLeft() instanceof TransientHttpException transientError
              && transientError.retryAfter() != null) {
            return Math.max(wait, transientError.retryAfter().toMillis());
          }
          return wait;
        })
        .build();
  }

  private CircuitBreaker newBreaker(String host) {
    CircuitBreakerConfig config =
        CircuitBreakerConfig.custom()
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
            .slidingWindowSize(settings.breakerWindowSize())
            .minimumNumberOfCalls(settings.breakerMinimumCalls())
            .failureRateThreshold(settings.breakerFailureRatePercent())
            .waitDurationInOpenState(settings.breakerOpenDuration())
            // A missing board (404) says nothing about the health of the host.
            .recordException(error -> error instanceof TransientHttpException)
            .build();
    CircuitBreaker breaker = CircuitBreaker.of(host, config);
    breaker
        .getEventPublisher()
        .onStateTransition(event ->
            log.warn("Circuit breaker for {} changed state: {}", host, event.getStateTransition()));
    return breaker;
  }

  private RateLimiter newLimiter(String host) {
    RateLimiterConfig config =
        RateLimiterConfig.custom()
            .limitForPeriod(1)
            .limitRefreshPeriod(settings.minRequestInterval())
            .timeoutDuration(settings.minRequestInterval().multipliedBy(20).plusSeconds(5))
            .build();
    return RateLimiter.of(host, config);
  }

  /** A failure worth retrying: timeout, connection error, 5xx or 429. */
  static final class TransientHttpException extends RuntimeException {
    private final transient Duration retryAfter;

    TransientHttpException(String message, Duration retryAfter) {
      super(message);
      this.retryAfter = retryAfter;
    }

    Duration retryAfter() {
      return retryAfter;
    }
  }

  /** A failure retrying cannot fix, such as 404 for an unknown board. */
  static final class PermanentHttpException extends RuntimeException {
    PermanentHttpException(String message) {
      super(message);
    }
  }
}
