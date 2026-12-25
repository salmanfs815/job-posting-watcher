package ca.salmanfs.watcher.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Everything configurable about the watcher, bound from {@code watcher.*} and validated at
 * start-up. Every property can be overridden with an environment variable, for example {@code
 * watcher.http.read-timeout} with {@code WATCHER_HTTP_READ_TIMEOUT}.
 *
 * @param mode {@code once} performs one run and exits; {@code scheduled} stays up and runs on cron
 * @param runnerEnabled set to false to start the application without running (used by tests)
 * @param watchlistPath location of the standalone watchlist file
 * @param lockKey PostgreSQL advisory-lock key that prevents overlapping runs
 */
@ConfigurationProperties("watcher")
@Validated
public record WatcherProperties(
    @NotNull @DefaultValue("once") Mode mode,
    @DefaultValue("true") boolean runnerEnabled,
    @NotBlank @DefaultValue("watchlist.yml") String watchlistPath,
    @DefaultValue("7310001") long lockKey,
    @Valid @NotNull @DefaultValue Targets targets,
    @Valid @NotNull @DefaultValue Client client,
    @Valid @NotNull @DefaultValue Http http,
    @Valid @NotNull @DefaultValue Sources sources,
    @Valid @NotNull @DefaultValue Dispatch dispatch,
    @Valid @NotNull @DefaultValue Retention retention,
    @Valid @NotNull @DefaultValue Sinks sinks,
    @Valid @NotNull @DefaultValue Assistant assistant,
    @Valid @NotNull @DefaultValue Telemetry telemetry,
    @Valid @NotNull @DefaultValue Schedule schedule) {

  /** How the process behaves after start-up. */
  public enum Mode {
    ONCE,
    SCHEDULED
  }

  /** Where the list of boards to watch comes from. */
  public enum TargetSource {
    YAML,
    ASSISTANT
  }

  /**
   * @param source {@code yaml} reads the watchlist file; {@code assistant} asks the assistant's API
   */
  public record Targets(@NotNull @DefaultValue("yaml") TargetSource source) {}

  /**
   * How the watcher identifies itself to job boards.
   *
   * @param contactUrl where a board operator can find out who is calling and why
   */
  public record Client(
      @NotBlank @DefaultValue("job-posting-watcher") String name,
      @NotBlank @DefaultValue("0.1.0") String version,
      @NotBlank @DefaultValue("https://github.com/salmanfs815/job-posting-watcher")
          String contactUrl) {

    public String userAgent() {
      return name + "/" + version + " (+" + contactUrl + ")";
    }
  }

  /** Timeouts, retries, rate limiting and circuit breaking for calls to job boards. */
  public record Http(
      @NotNull @DurationMin(millis = 100) @DefaultValue("5s") Duration connectTimeout,
      @NotNull @DurationMin(millis = 100) @DefaultValue("30s") Duration readTimeout,
      @Min(1) @Max(10) @DefaultValue("4") int maxAttempts,
      @NotNull @DurationMin(millis = 1) @DefaultValue("1s") Duration retryBaseDelay,
      @NotNull @DurationMin(millis = 1) @DefaultValue("20s") Duration retryMaxDelay,
      @NotNull @DurationMin(millis = 0) @DefaultValue("60s") Duration maxRetryAfter,
      @NotNull @DurationMin(millis = 1) @DefaultValue("1s") Duration minRequestInterval,
      @NotNull @DurationMin(millis = 0) @DefaultValue("24h") Duration fullFetchInterval,
      @Valid @NotNull @DefaultValue CircuitBreaker circuitBreaker) {}

  /** Per-host circuit breaker over a count-based sliding window. */
  public record CircuitBreaker(
      @DecimalMin("1") @DecimalMax("100") @DefaultValue("50") float failureRatePercent,
      @Min(2) @DefaultValue("10") int windowSize,
      @Min(1) @DefaultValue("10") int minimumCalls,
      @NotNull @DurationMin(millis = 1) @DefaultValue("60s") Duration openDuration) {}

  /** Base URLs of the job-board APIs; overridden only by tests and stubs. */
  public record Sources(
      @Valid @NotNull @DefaultValue Greenhouse greenhouse,
      @Valid @NotNull @DefaultValue Lever lever,
      @Valid @NotNull @DefaultValue Ashby ashby) {}

  public record Greenhouse(
      @NotBlank @DefaultValue("https://boards-api.greenhouse.io") String baseUrl) {}

  public record Lever(
      @NotBlank @DefaultValue("https://api.lever.co") String baseUrl,
      @NotBlank @DefaultValue("https://api.eu.lever.co") String euBaseUrl,
      @Min(1) @Max(1000) @DefaultValue("100") int pageSize,
      @Min(1) @DefaultValue("50") int maxPages) {}

  public record Ashby(@NotBlank @DefaultValue("https://api.ashbyhq.com") String baseUrl) {}

  /**
   * Outbox delivery retries: {@code next_attempt_at = now + min(base × 2^attempts, cap)} plus
   * jitter.
   */
  public record Dispatch(
      @NotNull @DurationMin(millis = 1) @DefaultValue("30s") Duration backoffBase,
      @NotNull @DurationMin(millis = 1) @DefaultValue("1h") Duration backoffCap,
      @Min(1) @DefaultValue("8") int maxAttempts,
      @DecimalMin("0") @DecimalMax("1") @DefaultValue("0.2") double jitterFactor) {}

  /** How long finished data is kept. */
  public record Retention(
      @NotNull @DurationMin(hours = 1) @DefaultValue("90d") Duration closedPostings,
      @NotNull @DurationMin(hours = 1) @DefaultValue("14d") Duration deliveredOutbox,
      @NotNull @DurationMin(hours = 1) @DefaultValue("90d") Duration runs) {}

  public record Sinks(
      @Valid @NotNull @DefaultValue EmailSink email,
      @Valid @NotNull @DefaultValue AssistantSink assistant) {}

  /**
   * @param enabled overrides {@code sinks.email.enabled} of the watchlist when set
   * @param to overrides {@code sinks.email.to} of the watchlist when set
   */
  public record EmailSink(
      Boolean enabled,
      @Email String to,
      @NotBlank @Email @DefaultValue("job-posting-watcher@localhost") String from,
      @NotNull @DefaultValue("[Job Watcher]") String subjectPrefix,
      @Min(1) @Max(500) @DefaultValue("10") int digestCap) {}

  /**
   * @param enabled overrides {@code sinks.assistant.enabled} of the watchlist when set
   */
  public record AssistantSink(Boolean enabled) {}

  /**
   * The assistant's internal API (integrated mode). The HMAC secret must match the one the
   * assistant was configured with; supply it via {@code WATCHER_ASSISTANT_HMAC_SECRET}, never in a
   * committed file.
   */
  public record Assistant(String baseUrl, String hmacSecret) {}

  /**
   * OpenTelemetry export. Off unless an OTLP endpoint is set ({@code
   * WATCHER_TELEMETRY_OTLP_ENDPOINT} or the standard {@code OTEL_EXPORTER_OTLP_ENDPOINT}).
   */
  public record Telemetry(
      String otlpEndpoint, @DefaultValue("job-posting-watcher") String serviceName) {}

  /**
   * Used in {@code scheduled} mode only.
   *
   * @param cron Spring cron expression (six fields); the default is every three hours
   * @param zone time zone the cron expression is evaluated in
   * @param runOnStartup whether to run once immediately instead of waiting for the first tick
   */
  public record Schedule(
      @NotBlank @DefaultValue("0 0 */3 * * *") String cron,
      @NotBlank @DefaultValue("UTC") String zone,
      @DefaultValue("true") boolean runOnStartup) {}
}
