package ca.salmanfs.watcher.adapters.sinks.email;

import ca.salmanfs.watcher.application.port.DeliveryResult;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.Sink;
import ca.salmanfs.watcher.domain.MatchCriteria;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingChange;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * Standalone-mode sink: one digest email per run with every pending new posting that matches the
 * user's criteria, grouped by company.
 *
 * <p>Rows are reported as delivered only after the SMTP server accepted the message. If sending
 * fails, every row is reported for retry and stays pending for the next run.
 */
public final class EmailDigestSink implements Sink {

  public static final String NAME = "email";

  private static final Logger log = LoggerFactory.getLogger(EmailDigestSink.class);

  private final JavaMailSender mailSender;
  private final DigestRenderer renderer;
  private final MatchCriteria criteria;
  private final EmailSettings settings;

  public EmailDigestSink(
      JavaMailSender mailSender,
      DigestRenderer renderer,
      MatchCriteria criteria,
      EmailSettings settings) {
    this.mailSender = mailSender;
    this.renderer = renderer;
    this.criteria = criteria;
    this.settings = settings;
  }

  @Override
  public String name() {
    return NAME;
  }

  /** Only new postings that match the criteria are worth an email. */
  @Override
  public boolean accepts(PostingChange change) {
    return change instanceof PostingChange.Created created && criteria.matches(created.posting());
  }

  /** Unbounded: the digest contains all pending rows, so there is exactly one email per run. */
  @Override
  public int maxBatchSize() {
    return Integer.MAX_VALUE;
  }

  @Override
  public Map<Long, DeliveryResult> deliver(List<OutboxEntry> entries) {
    Map<Long, DeliveryResult> results = new HashMap<>();
    List<OutboxEntry> sendable = new ArrayList<>();
    for (OutboxEntry entry : entries) {
      if (entry.event().posting() == null) {
        results.put(entry.id(), DeliveryResult.rejected("Event has no posting to put in a digest"));
      } else {
        sendable.add(entry);
      }
    }
    if (sendable.isEmpty()) {
      return results;
    }

    List<Posting> postings = sendable.stream().map(entry -> entry.event().posting()).toList();
    DeliveryResult outcome;
    try {
      DigestRenderer.Rendered digest = renderer.render(postings, settings.subjectPrefix());
      MimeMessage message = mailSender.createMimeMessage();
      MimeMessageHelper helper =
          new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
      helper.setFrom(settings.from());
      helper.setTo(settings.to());
      helper.setSubject(digest.subject());
      helper.setText(digest.text(), digest.html());
      mailSender.send(message);
      log.info("Sent digest with {} postings to {}", postings.size(), settings.to());
      outcome = DeliveryResult.delivered();
    } catch (MailException | MessagingException e) {
      log.warn("Digest email could not be sent; {} rows stay pending", sendable.size(), e);
      outcome = DeliveryResult.retry("SMTP delivery failed: " + rootMessage(e));
    }
    for (OutboxEntry entry : sendable) {
      results.put(entry.id(), outcome);
    }
    return results;
  }

  private static String rootMessage(Throwable error) {
    Throwable root = error;
    while (root.getCause() != null && root.getCause() != root) {
      root = root.getCause();
    }
    return root.getClass().getSimpleName()
        + (root.getMessage() == null ? "" : ": " + root.getMessage());
  }
}
