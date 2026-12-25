package ca.salmanfs.watcher.config;

import ca.salmanfs.watcher.adapters.persistence.postgres.JdbcOutboxRepository;
import ca.salmanfs.watcher.adapters.persistence.postgres.JdbcPostingRepository;
import ca.salmanfs.watcher.adapters.persistence.postgres.JdbcRunRepository;
import ca.salmanfs.watcher.adapters.persistence.postgres.JdbcWatchTargetStateRepository;
import ca.salmanfs.watcher.adapters.persistence.postgres.PostgresRunLock;
import ca.salmanfs.watcher.adapters.persistence.postgres.SpringUnitOfWork;
import ca.salmanfs.watcher.adapters.sinks.assistant.AssistantSink;
import ca.salmanfs.watcher.adapters.sinks.email.DigestRenderer;
import ca.salmanfs.watcher.adapters.sinks.email.EmailDigestSink;
import ca.salmanfs.watcher.adapters.sinks.email.EmailSettings;
import ca.salmanfs.watcher.adapters.sources.ashby.AshbyBoardClient;
import ca.salmanfs.watcher.adapters.sources.greenhouse.GreenhouseBoardClient;
import ca.salmanfs.watcher.adapters.sources.lever.LeverBoardClient;
import ca.salmanfs.watcher.adapters.sources.support.AssistantHttpClient;
import ca.salmanfs.watcher.adapters.sources.support.BoardHttpClient;
import ca.salmanfs.watcher.adapters.sources.support.HttpSettings;
import ca.salmanfs.watcher.adapters.targets.assistant.AssistantWatchTargetSource;
import ca.salmanfs.watcher.adapters.targets.yaml.InvalidWatchlistException;
import ca.salmanfs.watcher.adapters.targets.yaml.Watchlist;
import ca.salmanfs.watcher.adapters.targets.yaml.WatchlistLoader;
import ca.salmanfs.watcher.adapters.targets.yaml.YamlWatchTargetSource;
import ca.salmanfs.watcher.adapters.telemetry.otel.OtelMetrics;
import ca.salmanfs.watcher.adapters.telemetry.otel.OtelTracer;
import ca.salmanfs.watcher.application.DispatchOutbox;
import ca.salmanfs.watcher.application.IngestTarget;
import ca.salmanfs.watcher.application.PruneData;
import ca.salmanfs.watcher.application.RunWatcher;
import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.CompanyBoardClient;
import ca.salmanfs.watcher.application.port.Metrics;
import ca.salmanfs.watcher.application.port.OutboxRepository;
import ca.salmanfs.watcher.application.port.PostingRepository;
import ca.salmanfs.watcher.application.port.RunLock;
import ca.salmanfs.watcher.application.port.RunRepository;
import ca.salmanfs.watcher.application.port.Sink;
import ca.salmanfs.watcher.application.port.UnitOfWork;
import ca.salmanfs.watcher.application.port.WatchTargetSource;
import ca.salmanfs.watcher.application.port.WatchTargetStateRepository;
import ca.salmanfs.watcher.domain.BackoffPolicy;
import ca.salmanfs.watcher.domain.RetentionPolicy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the hexagon: the use cases are plain classes, and this is the only place that knows which
 * adapter implements which port.
 */
@Configuration(proxyBeanMethods = false)
public class WatcherConfiguration {

  private static final Logger log = LoggerFactory.getLogger(WatcherConfiguration.class);

  // ---------------------------------------------------------------- ports: time, persistence

  @Bean
  @ConditionalOnMissingBean
  Clock clock() {
    return Instant::now;
  }

  /** Closed (flushed) when the context closes, before the short-lived process exits. */
  @Bean(destroyMethod = "close")
  OtelTracer otelTracer(WatcherProperties properties) {
    WatcherProperties.Telemetry telemetry = properties.telemetry();
    return new OtelTracer(telemetry.serviceName(), telemetry.otlpEndpoint());
  }

  /** Off (records nothing) unless an OTLP endpoint is set, like trace export. */
  @Bean
  Metrics metrics(WatcherProperties properties) {
    WatcherProperties.Telemetry telemetry = properties.telemetry();
    String endpoint = telemetry.otlpEndpoint();
    return endpoint == null || endpoint.isBlank()
        ? Metrics.NOOP
        : new OtelMetrics(telemetry.serviceName(), endpoint);
  }

  @Bean
  AssistantHttpClient assistantHttpClient(
      WatcherProperties properties, OtelTracer tracer, Clock clock) {
    WatcherProperties.Assistant assistant = properties.assistant();
    String baseUrl = assistant.baseUrl() == null ? "" : assistant.baseUrl().strip();
    return new AssistantHttpClient(
        baseUrl.isEmpty() ? "http://localhost:8000" : baseUrl,
        assistant.hmacSecret() == null ? "" : assistant.hmacSecret(),
        properties.http().connectTimeout(),
        properties.http().readTimeout(),
        properties.client().userAgent(),
        tracer,
        clock);
  }

  private void requireAssistantConfigured(WatcherProperties properties, String feature) {
    WatcherProperties.Assistant assistant = properties.assistant();
    if (assistant.baseUrl() == null
        || assistant.baseUrl().isBlank()
        || assistant.hmacSecret() == null
        || assistant.hmacSecret().isBlank()) {
      throw new InvalidConfigurationException(
          feature + " needs the assistant connection configured.",
          "Set WATCHER_ASSISTANT_BASE_URL and WATCHER_ASSISTANT_HMAC_SECRET (the secret must"
              + " match the assistant's).");
    }
  }

  @Bean
  PostingRepository postingRepository(JdbcClient jdbc, JsonMapper json) {
    return new JdbcPostingRepository(jdbc, json);
  }

  @Bean
  OutboxRepository outboxRepository(JdbcClient jdbc, JsonMapper json) {
    return new JdbcOutboxRepository(jdbc, json);
  }

  @Bean
  RunRepository runRepository(JdbcClient jdbc) {
    return new JdbcRunRepository(jdbc);
  }

  @Bean
  WatchTargetStateRepository watchTargetStateRepository(JdbcClient jdbc) {
    return new JdbcWatchTargetStateRepository(jdbc);
  }

  @Bean
  UnitOfWork unitOfWork(PlatformTransactionManager transactionManager) {
    return new SpringUnitOfWork(transactionManager);
  }

  @Bean
  RunLock runLock(DataSource dataSource, WatcherProperties properties) {
    return new PostgresRunLock(dataSource, properties.lockKey());
  }

  // ---------------------------------------------------------------- sources

  @Bean
  BoardHttpClient boardHttpClient(WatcherProperties properties) {
    WatcherProperties.Http http = properties.http();
    return new BoardHttpClient(
        new HttpSettings(
            properties.client().userAgent(),
            http.connectTimeout(),
            http.readTimeout(),
            http.maxAttempts(),
            http.retryBaseDelay(),
            http.retryMaxDelay(),
            http.maxRetryAfter(),
            http.minRequestInterval(),
            http.circuitBreaker().failureRatePercent(),
            http.circuitBreaker().windowSize(),
            http.circuitBreaker().minimumCalls(),
            http.circuitBreaker().openDuration()));
  }

  @Bean
  CompanyBoardClient greenhouseClient(BoardHttpClient http, WatcherProperties properties) {
    return new GreenhouseBoardClient(http, properties.sources().greenhouse().baseUrl());
  }

  @Bean
  CompanyBoardClient leverClient(BoardHttpClient http, WatcherProperties properties) {
    WatcherProperties.Lever lever = properties.sources().lever();
    return new LeverBoardClient(
        http, lever.baseUrl(), lever.euBaseUrl(), lever.pageSize(), lever.maxPages());
  }

  @Bean
  CompanyBoardClient ashbyClient(BoardHttpClient http, WatcherProperties properties) {
    return new AshbyBoardClient(http, properties.sources().ashby().baseUrl());
  }

  // ---------------------------------------------------------------- targets

  /**
   * The standalone watchlist. Required when targets come from YAML; when they come from the
   * assistant it is optional and only contributes match criteria and sink switches.
   */
  @Bean
  Watchlist watchlist(WatcherProperties properties) {
    Path path = Path.of(properties.watchlistPath());
    boolean required = properties.targets().source() == WatcherProperties.TargetSource.YAML;
    if (!required && !Files.isRegularFile(path)) {
      return Watchlist.empty();
    }
    try {
      return WatchlistLoader.load(path);
    } catch (InvalidWatchlistException e) {
      throw new InvalidConfigurationException(
          e.getMessage(),
          "Fix the watchlist file (see watchlist.example.yml for the format), or point"
              + " WATCHER_WATCHLIST_PATH at the right file.",
          e);
    }
  }

  @Bean
  WatchTargetSource watchTargetSource(
      WatcherProperties properties,
      Watchlist watchlist,
      AssistantHttpClient assistantClient,
      JsonMapper json) {
    return switch (properties.targets().source()) {
      case YAML -> new YamlWatchTargetSource(watchlist);
      case ASSISTANT -> {
        requireAssistantConfigured(properties, "watcher.targets.source=assistant");
        yield new AssistantWatchTargetSource(assistantClient, json);
      }
    };
  }

  // ---------------------------------------------------------------- sinks

  @Bean
  EnabledSinks enabledSinks(
      WatcherProperties properties,
      Watchlist watchlist,
      ObjectProvider<JavaMailSender> mailSender,
      AssistantHttpClient assistantClient,
      JsonMapper json) {
    List<Sink> sinks = new ArrayList<>();

    WatcherProperties.EmailSink email = properties.sinks().email();
    boolean emailEnabled =
        email.enabled() != null ? email.enabled() : Boolean.TRUE.equals(watchlist.emailEnabled());
    if (emailEnabled) {
      String to = email.to() != null && !email.to().isBlank() ? email.to() : watchlist.emailTo();
      if (to == null || to.isBlank() || !to.contains("@")) {
        throw new InvalidConfigurationException(
            "The email sink is enabled but no valid recipient is configured.",
            "Set sinks.email.to in the watchlist, or WATCHER_SINKS_EMAIL_TO.");
      }
      JavaMailSender sender = mailSender.getIfAvailable();
      if (sender == null) {
        throw new InvalidConfigurationException(
            "The email sink is enabled but no SMTP server is configured.",
            "Set SPRING_MAIL_HOST (and port, username and password as your provider requires),"
                + " or disable the email sink.");
      }
      sinks.add(
          new EmailDigestSink(
              sender,
              new DigestRenderer(),
              watchlist.criteria(),
              new EmailSettings(
                  email.from(), to.strip(), email.subjectPrefix(), email.digestCap())));
    }

    Boolean assistantOverride = properties.sinks().assistant().enabled();
    boolean assistantEnabled =
        assistantOverride != null
            ? assistantOverride
            : Boolean.TRUE.equals(watchlist.assistantEnabled());
    if (assistantEnabled) {
      requireAssistantConfigured(properties, "The assistant sink");
      sinks.add(new AssistantSink(assistantClient, json));
    }

    if (sinks.isEmpty()) {
      log.warn("No sink is enabled: changes will be recorded but delivered nowhere");
    }
    return new EnabledSinks(sinks);
  }

  // ---------------------------------------------------------------- use cases

  @Bean
  IngestTarget ingestTarget(
      List<CompanyBoardClient> clients,
      PostingRepository postings,
      OutboxRepository outbox,
      WatchTargetStateRepository targetStates,
      UnitOfWork unitOfWork,
      EnabledSinks sinks,
      Clock clock,
      WatcherProperties properties,
      OtelTracer tracer,
      Metrics metrics) {
    return new IngestTarget(
        clients,
        postings,
        outbox,
        targetStates,
        unitOfWork,
        sinks.sinks(),
        clock,
        properties.http().fullFetchInterval(),
        tracer,
        metrics);
  }

  @Bean
  DispatchOutbox dispatchOutbox(
      EnabledSinks sinks,
      OutboxRepository outbox,
      UnitOfWork unitOfWork,
      WatcherProperties properties,
      Clock clock,
      OtelTracer tracer,
      Metrics metrics) {
    WatcherProperties.Dispatch dispatch = properties.dispatch();
    BackoffPolicy backoff;
    try {
      backoff =
          new BackoffPolicy(
              dispatch.backoffBase(),
              dispatch.backoffCap(),
              dispatch.maxAttempts(),
              dispatch.jitterFactor());
    } catch (IllegalArgumentException e) {
      throw new InvalidConfigurationException(
          "watcher.dispatch is invalid: " + e.getMessage(),
          "Check WATCHER_DISPATCH_BACKOFF_BASE and WATCHER_DISPATCH_BACKOFF_CAP.",
          e);
    }
    return new DispatchOutbox(
        sinks.sinks(),
        outbox,
        unitOfWork,
        backoff,
        clock,
        () -> ThreadLocalRandom.current().nextDouble(),
        tracer,
        metrics);
  }

  @Bean
  PruneData pruneData(
      PostingRepository postings,
      OutboxRepository outbox,
      RunRepository runs,
      WatcherProperties properties,
      Clock clock) {
    WatcherProperties.Retention retention = properties.retention();
    return new PruneData(
        postings,
        outbox,
        runs,
        new RetentionPolicy(
            retention.closedPostings(), retention.deliveredOutbox(), retention.runs()),
        clock);
  }

  @Bean
  RunWatcher runWatcher(
      RunLock runLock,
      WatchTargetSource targetSource,
      IngestTarget ingestTarget,
      DispatchOutbox dispatchOutbox,
      PruneData pruneData,
      RunRepository runs,
      OutboxRepository outbox,
      Clock clock,
      OtelTracer tracer,
      Metrics metrics) {
    return new RunWatcher(
        runLock,
        targetSource,
        ingestTarget,
        dispatchOutbox,
        pruneData,
        runs,
        outbox,
        clock,
        tracer,
        metrics);
  }
}
