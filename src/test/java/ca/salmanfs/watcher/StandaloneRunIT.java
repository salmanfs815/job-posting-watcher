package ca.salmanfs.watcher;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.adapters.Fixtures;
import ca.salmanfs.watcher.adapters.persistence.postgres.PostgresTestDatabase;
import ca.salmanfs.watcher.application.RunWatcher;
import ca.salmanfs.watcher.domain.Run;
import ca.salmanfs.watcher.domain.RunStatus;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * A full standalone run: real Spring wiring, WireMock job boards, PostgreSQL in a container, and
 * GreenMail as the SMTP server.
 */
@SpringBootTest
@Testcontainers
class StandaloneRunIT {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer(PostgresTestDatabase.IMAGE);

  @RegisterExtension
  static WireMockExtension boards =
      WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

  @RegisterExtension static GreenMailExtension smtp = new GreenMailExtension(ServerSetupTest.SMTP);

  private static final String WATCHLIST =
      """
      targets:
        companyBoards:
          - { platform: greenhouse, token: examplecorp }
          - { platform: lever, token: examplelabs, name: Example Labs }
          - { platform: ashby, token: examplestartup, name: Example Startup }
      criteria:
        includeKeywords: ["engineer", "engineering"]
        excludeKeywords: ["intern", "manager"]
        titleOnly: true
      sinks:
        email:
          enabled: true
          to: you@example.test
        assistant:
          enabled: false
      """;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) throws IOException {
    Path watchlist = Files.createTempFile("watchlist", ".yml");
    Files.writeString(watchlist, WATCHLIST);
    registry.add("watcher.watchlist-path", watchlist::toString);
    registry.add("watcher.runner-enabled", () -> "false");
    registry.add("watcher.sources.greenhouse.base-url", boards::baseUrl);
    registry.add("watcher.sources.lever.base-url", boards::baseUrl);
    registry.add("watcher.sources.ashby.base-url", boards::baseUrl);
    registry.add("watcher.http.retry-base-delay", () -> "10ms");
    registry.add("watcher.http.retry-max-delay", () -> "20ms");
    registry.add("watcher.http.min-request-interval", () -> "1ms");
    registry.add("watcher.http.max-attempts", () -> "2");
    registry.add("watcher.dispatch.backoff-base", () -> "1ms");
    registry.add("watcher.dispatch.backoff-cap", () -> "1ms");
    registry.add("spring.mail.host", () -> "127.0.0.1");
    registry.add("spring.mail.port", () -> ServerSetupTest.SMTP.getPort());
    registry.add("spring.mail.properties.mail.smtp.connectiontimeout", () -> "2000");
    registry.add("logging.structured.format.console", () -> "");
  }

  @Autowired RunWatcher runWatcher;
  @Autowired JdbcClient jdbc;

  @BeforeEach
  void setUp() {
    jdbc.sql("TRUNCATE posting, outbox, run, watch_target_state RESTART IDENTITY").update();
    boards.resetAll();
    stubBoards("ashby/board.json");
  }

  private void stubBoards(String ashbyFixture) {
    boards.stubFor(
        get(urlPathEqualTo("/v1/boards/examplecorp/jobs"))
            .willReturn(okJson(Fixtures.read("greenhouse/board.json"))));
    boards.stubFor(
        get(urlPathEqualTo("/v0/postings/examplelabs"))
            .willReturn(okJson(Fixtures.read("lever/postings.json"))));
    boards.stubFor(
        get(urlPathEqualTo("/posting-api/job-board/examplestartup"))
            .willReturn(okJson(Fixtures.read(ashbyFixture))));
  }

  private int count(String sql) {
    return jdbc.sql(sql).query(Integer.class).single();
  }

  @Test
  void firstRunSendsOneDigestAndSecondRunSendsNothing() throws Exception {
    Run first = runWatcher.run("once");

    assertThat(first.status()).isEqualTo(RunStatus.SUCCEEDED);
    assertThat(first.targetsSucceeded()).isEqualTo(3);
    assertThat(first.postingsCreated()).isEqualTo(12);
    assertThat(count("SELECT count(*) FROM posting")).isEqualTo(12);

    MimeMessage[] messages = smtp.getReceivedMessages();
    assertThat(messages).hasSize(1);
    String digest = GreenMailUtil.getWholeMessage(messages[0]);
    assertThat(digest)
        .contains("Backend Engineer, Example Corp Orbit", "Android Engineer III", "Example Labs")
        .doesNotContain("Associate Renewals Manager", "Engineering Manager - Canada");
    int emailed = count("SELECT count(*) FROM outbox WHERE sink = 'email'");
    assertThat(first.outboxDelivered()).isEqualTo(emailed);
    assertThat(messages[0].getSubject()).startsWith("[Job Watcher] " + emailed + " new postings");

    Run second = runWatcher.run("once");

    assertThat(second.status()).isEqualTo(RunStatus.SUCCEEDED);
    assertThat(second.postingsCreated()).isZero();
    assertThat(second.outboxDelivered()).isZero();
    assertThat(smtp.getReceivedMessages()).as("nothing re-sent").hasSize(1);
    assertThat(count("SELECT count(*) FROM run WHERE exit_status = 'SUCCEEDED'")).isEqualTo(2);
  }

  @Test
  void boardAnsweringNotModifiedKeepsItsPostingsOpen() {
    boards.stubFor(
        get(urlPathEqualTo("/v1/boards/examplecorp/jobs"))
            .willReturn(
                okJson(Fixtures.read("greenhouse/board.json")).withHeader("ETag", "W/\"v1\"")));
    runWatcher.run("once");
    boards.stubFor(
        get(urlPathEqualTo("/v1/boards/examplecorp/jobs"))
            .withHeader("If-None-Match", matching("W/\"v1.*"))
            .willReturn(aResponse().withStatus(304)));

    Run run = runWatcher.run("once");

    assertThat(run.status()).isEqualTo(RunStatus.SUCCEEDED);
    assertThat(run.postingsClosed()).isZero();
    assertThat(count("SELECT count(*) FROM posting WHERE closed_at IS NOT NULL")).isZero();
    boards.verify(
        1,
        getRequestedFor(urlPathEqualTo("/v1/boards/examplecorp/jobs"))
            .withHeader("If-None-Match", matching("W/\"v1.*")));
  }

  @Test
  void smtpOutageLeavesRowsPendingAndTheNextRunDeliversThem() throws Exception {
    smtp.stop();
    Run down = runWatcher.run("once");

    int pending = count("SELECT count(*) FROM outbox WHERE status = 'PENDING' AND sink = 'email'");
    assertThat(pending).isPositive();
    assertThat(down.outboxDelivered()).isZero();
    assertThat(
            jdbc.sql("SELECT DISTINCT last_error FROM outbox WHERE sink = 'email'")
                .query(String.class)
                .single())
        .startsWith("SMTP delivery failed");

    smtp.start();
    Thread.sleep(5); // let the 1 ms backoff elapse
    Run recovered = runWatcher.run("once");

    assertThat(recovered.outboxDelivered()).isEqualTo(pending);
    assertThat(smtp.getReceivedMessages()).hasSize(1);
    assertThat(count("SELECT count(*) FROM outbox WHERE status = 'PENDING'")).isZero();
  }

  @Test
  void failedFetchSkipsClosureWhileOtherBoardsStillCloseAndCreate() {
    runWatcher.run("once");

    boards.resetAll();
    stubBoards("ashby/edge-cases.json");
    boards.stubFor(
        get(urlPathEqualTo("/v1/boards/examplecorp/jobs")).willReturn(aResponse().withStatus(500)));
    Run run = runWatcher.run("once");

    assertThat(run.status()).isEqualTo(RunStatus.PARTIAL);
    assertThat(run.targetsFailed()).isEqualTo(1);
    assertThat(run.postingsClosed()).as("the four original Ashby jobs").isEqualTo(4);
    assertThat(run.postingsCreated()).as("the two listed edge-case Ashby jobs").isEqualTo(2);
    assertThat(
            count(
                "SELECT count(*) FROM posting WHERE target_key = 'greenhouse:examplecorp'"
                    + " AND closed_at IS NULL"))
        .as("greenhouse postings stay open because its fetch failed")
        .isEqualTo(4);
    assertThat(
            jdbc.sql(
                    "SELECT consecutive_failures FROM watch_target_state"
                        + " WHERE target_key = 'greenhouse:examplecorp'")
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }
}
