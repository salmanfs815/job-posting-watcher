package ca.salmanfs.watcher.adapters.sinks.email;

import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.application.port.DeliveryResult;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.domain.MatchCriteria;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.TestPostings;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessagePreparator;

class EmailDigestCapTest {

  private static JavaMailSender fakeSender(AtomicReference<MimeMessage> sent, boolean fail) {
    Session session = Session.getInstance(new Properties());
    return new JavaMailSender() {
      public MimeMessage createMimeMessage() {
        return new MimeMessage(session);
      }

      public MimeMessage createMimeMessage(java.io.InputStream contentStream) {
        return new MimeMessage(session);
      }

      public void send(MimeMessage... mimeMessages) {
        if (fail) {
          throw new MailSendException("smtp down");
        }
        sent.set(mimeMessages[0]);
      }

      public void send(MimeMessagePreparator... preparators) {}

      public void send(SimpleMailMessage... simpleMessages) {}
    };
  }

  private static OutboxEntry entry(long id, Instant createdAt) {
    return new OutboxEntry(
        id,
        OutboxEvent.of(
            UUID.randomUUID(),
            "email",
            new PostingChange.Created(TestPostings.posting(Long.toString(id))),
            createdAt),
        0,
        null,
        createdAt);
  }

  private static EmailDigestSink sink(JavaMailSender sender, int cap) {
    return new EmailDigestSink(
        sender,
        new DigestRenderer(),
        MatchCriteria.matchAll(),
        new EmailSettings("watcher@example.test", "you@example.test", "[Job Watcher]", cap));
  }

  @Test
  void keepsMostRecentAndSuppressesOlderWithReason() throws Exception {
    Instant base = Instant.parse("2026-12-01T00:00:00Z");
    List<OutboxEntry> entries =
        List.of(entry(1, base), entry(2, base.plusSeconds(60)), entry(3, base.plusSeconds(120)));
    AtomicReference<MimeMessage> sent = new AtomicReference<>();

    Map<Long, DeliveryResult> results = sink(fakeSender(sent, false), 2).deliver(entries);

    assertThat(results.get(3L)).isInstanceOf(DeliveryResult.Delivered.class);
    assertThat(results.get(2L)).isInstanceOf(DeliveryResult.Delivered.class);
    assertThat(results.get(1L))
        .isInstanceOfSatisfying(
            DeliveryResult.Suppressed.class, r -> assertThat(r.reason()).contains("digest cap"));
    assertThat(sent.get().getSubject()).contains("2 new postings");
  }

  @Test
  void smtpFailureSuppressesNothing() {
    Instant base = Instant.parse("2026-12-01T00:00:00Z");
    Map<Long, DeliveryResult> results =
        sink(fakeSender(new AtomicReference<>(), true), 1)
            .deliver(List.of(entry(1, base), entry(2, base.plusSeconds(60))));
    assertThat(results.values()).allMatch(r -> r instanceof DeliveryResult.Retry);
  }

  @Test
  void rendererNotesHeldBackCount() {
    DigestRenderer.Rendered digest =
        new DigestRenderer().render(List.of(TestPostings.posting("1")), "[Job Watcher]", 4);
    assertThat(digest.text()).contains("4 older matching postings were held back");
    assertThat(digest.html()).contains("held back by the digest cap");
  }
}
