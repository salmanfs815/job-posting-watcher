package ca.salmanfs.watcher.config;

import ca.salmanfs.watcher.adapters.persistence.postgres.JdbcOutboxRepository;
import ca.salmanfs.watcher.adapters.persistence.postgres.JdbcPostingRepository;
import ca.salmanfs.watcher.adapters.persistence.postgres.JdbcRunRepository;
import ca.salmanfs.watcher.adapters.persistence.postgres.JdbcWatchTargetStateRepository;
import ca.salmanfs.watcher.adapters.persistence.postgres.PostgresRunLock;
import ca.salmanfs.watcher.adapters.persistence.postgres.SpringUnitOfWork;
import ca.salmanfs.watcher.adapters.sinks.email.DigestRenderer;
import ca.salmanfs.watcher.adapters.sinks.email.EmailDigestSink;
import ca.salmanfs.watcher.adapters.sinks.email.EmailSettings;
import ca.salmanfs.watcher.adapters.sources.ashby.AshbyBoardClient;
import ca.salmanfs.watcher.adapters.sources.greenhouse.GreenhouseBoardClient;
import ca.salmanfs.watcher.adapters.sources.lever.LeverBoardClient;
import ca.salmanfs.watcher.adapters.sources.support.BoardHttpClient;
import ca.salmanfs.watcher.adapters.sources.support.HttpSettings;
import ca.salmanfs.watcher.adapters.targets.yaml.InvalidWatchlistException;
import ca.salmanfs.watcher.adapters.targets.yaml.Watchlist;
import ca.salmanfs.watcher.adapters.targets.yaml.WatchlistLoader;
import ca.salmanfs.watcher.adapters.targets.yaml.YamlWatchTargetSource;
import ca.salmanfs.watcher.application.DispatchOutbox;
import ca.salmanfs.watcher.application.IngestTarget;
import ca.salmanfs.watcher.application.PruneData;
import ca.salmanfs.watcher.application.RunWatcher;
import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.CompanyBoardClient;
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
import com.fasterxml.jackson.databind.ObjectMapper;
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

  @Bean
  PostingRepository postingRepository(JdbcClient jdbc, ObjectMapper json) {
    return new JdbcPostingRepository(jdbc, json);
  }

  @Bean
  OutboxRepository outboxRepository(JdbcClient jdbc, ObjectMapper json) {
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
  WatchTargetSource watchTargetSource(WatcherProperties properties, Watchlist watchlist) {
    return switch (properties.targets().source()) {
      case YAML -> new YamlWatchTargetSource(watchlist);
      case ASSISTANT ->
          throw new InvalidConfigurationException(
              "watcher.targets.source=assistant is not available yet: the assistant watch-target"
                  + " source arrives with integrated mode (Phase 2).",
              "Set watcher.targets.source=yaml (WATCHER_TARGETS_SOURCE=yaml) and provide a"
                  + " watchlist file.");
    };
  }

  // ---------------------------------------------------------------- sinks

  @Bean
  EnabledSinks enabledSinks(
      WatcherProperties properties,
      Watchlist watchlist,
      ObjectProvider<JavaMailSender> mailSender) {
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
              new EmailSettings(email.from(), to.strip(), email.subjectPrefix())));
    }

    Boolean assistantOverride = properties.sinks().assistant().enabled();
    boolean assistantEnabled =
        assistantOverride != null
            ? assistantOverride
            : Boolean.TRUE.equals(watchlist.assistantEnabled());
    if (assistantEnabled) {
      throw new InvalidConfigurationException(
          "The assistant sink is enabled but not available yet: it arrives with integrated mode"
              + " (Phase 2).",
          "Set sinks.assistant.enabled to false in the watchlist"
              + " (or WATCHER_SINKS_ASSISTANT_ENABLED=false).");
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
      Clock clock) {
    return new IngestTarget(
        clients, postings, outbox, targetStates, unitOfWork, sinks.sinks(), clock);
  }

  @Bean
  DispatchOutbox dispatchOutbox(
      EnabledSinks sinks,
      OutboxRepository outbox,
      UnitOfWork unitOfWork,
      WatcherProperties properties,
      Clock clock) {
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
        () -> ThreadLocalRandom.current().nextDouble());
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
      Clock clock) {
    return new RunWatcher(
        runLock, targetSource, ingestTarget, dispatchOutbox, pruneData, runs, outbox, clock);
  }
}
