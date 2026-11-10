package ca.salmanfs.watcher.adapters.sinks.email;

import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.application.port.DeliveryResult;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.domain.MatchCriteria;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.TestPostings;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.mail.javamail.JavaMailSenderImpl;

class EmailDigestSinkIT {

  @RegisterExtension
  static GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.SMTP);

  private static final EmailSettings SETTINGS =
      new EmailSettings("watcher@example.test", "you@example.test", "[Job Watcher]");

  private static EmailDigestSink sink(int port) {
    JavaMailSenderImpl sender = new JavaMailSenderImpl();
    sender.setHost("127.0.0.1");
    sender.setPort(port);
    sender.getJavaMailProperties().put("mail.smtp.connectiontimeout", "2000");
    return new EmailDigestSink(sender, new DigestRenderer(), MatchCriteria.matchAll(), SETTINGS);
  }

  private static OutboxEntry entry(long id, String externalId, String title) {
    return new OutboxEntry(
        id,
        OutboxEvent.of(
            UUID.randomUUID(),
            "email",
            new PostingChange.Created(TestPostings.posting(externalId, title).build()),
            Instant.now()),
        0,
        null,
        Instant.now());
  }

  @Test
  void sendsOneMultipartDigestForTheWholeBatch() throws Exception {
    Map<Long, DeliveryResult> results =
        sink(ServerSetupTest.SMTP.getPort())
            .deliver(List.of(entry(1, "1", "Backend Engineer"), entry(2, "2", "API Engineer")));

    assertThat(results).containsOnlyKeys(1L, 2L);
    assertThat(results.values()).allMatch(result -> result instanceof DeliveryResult.Delivered);

    MimeMessage[] messages = greenMail.getReceivedMessages();
    assertThat(messages).hasSize(1);
    MimeMessage message = messages[0];
    assertThat(message.getSubject()).isEqualTo("[Job Watcher] 2 new postings at 1 company");
    assertThat(message.getAllRecipients()[0].toString()).isEqualTo("you@example.test");
    assertThat(message.getFrom()[0].toString()).isEqualTo("watcher@example.test");
    assertThat(message.getContent()).isInstanceOf(MimeMultipart.class);
    String raw = GreenMailUtil.getWholeMessage(message);
    assertThat(raw).contains("text/plain", "text/html", "API Engineer", "Backend Engineer");
  }

  @Test
  void smtpFailureLeavesEveryRowForRetry() {
    Map<Long, DeliveryResult> results =
        sink(1).deliver(List.of(entry(1, "1", "Backend Engineer"), entry(2, "2", "API Engineer")));

    assertThat(results.values())
        .hasSize(2)
        .allSatisfy(result ->
            assertThat(result)
                .isInstanceOfSatisfying(
                    DeliveryResult.Retry.class,
                    retry -> assertThat(retry.error()).startsWith("SMTP delivery failed")));
    assertThat(greenMail.getReceivedMessages()).isEmpty();
  }

  @Test
  void acceptsOnlyMatchingNewPostings() {
    EmailDigestSink sink =
        new EmailDigestSink(
            new JavaMailSenderImpl(),
            new DigestRenderer(),
            new MatchCriteria(List.of("java"), List.of(), true, List.of(), null),
            SETTINGS);
    var javaPosting = TestPostings.posting("1", "Java Developer").build();

    assertThat(sink.accepts(new PostingChange.Created(javaPosting))).isTrue();
    assertThat(
            sink.accepts(new PostingChange.Created(TestPostings.posting("2", "Designer").build())))
        .isFalse();
    assertThat(sink.accepts(new PostingChange.Updated(javaPosting, false))).isFalse();
    assertThat(sink.accepts(new PostingChange.Closed(javaPosting.key()))).isFalse();
    assertThat(sink.name()).isEqualTo("email");
  }

  @Test
  void eventWithoutPostingIsRejected() {
    OutboxEntry closed =
        new OutboxEntry(
            7,
            OutboxEvent.of(
                UUID.randomUUID(),
                "email",
                new PostingChange.Closed(TestPostings.posting("1").key()),
                Instant.now()),
            0,
            null,
            Instant.now());

    assertThat(sink(ServerSetupTest.SMTP.getPort()).deliver(List.of(closed)).get(7L))
        .isInstanceOf(DeliveryResult.Rejected.class);
    assertThat(greenMail.getReceivedMessages()).isEmpty();
  }
}
