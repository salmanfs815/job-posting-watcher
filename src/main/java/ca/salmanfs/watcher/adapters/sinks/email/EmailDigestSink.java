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
import java.util.Comparator;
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
 *
 * <p>The digest is capped (default 10): only the most recent pending postings are sent, because a
 * huge backlog after an outage is not worth reading. Older rows are reported {@code Suppressed}
 * with the reason recorded — but only once the capped digest actually went out; if sending fails,
 * everything stays pending and the cap is re-applied next run. The digest notes how many were held
 * back.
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

  /** Unbounded claim: the cap is applied inside, so there is exactly one email per run. */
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

    // Most recent first; the cap keeps the newest, older rows are held back.
    sendable.sort(
        Comparator.comparing(OutboxEntry::createdAt).reversed().thenComparing(OutboxEntry::id));
    int cap = Math.max(1, settings.digestCap());
    List<OutboxEntry> included = sendable.subList(0, Math.min(cap, sendable.size()));
    List<OutboxEntry> heldBack = sendable.subList(included.size(), sendable.size());
    List<Posting> postings = included.stream().map(entry -> entry.event().posting()).toList();
    DeliveryResult outcome;
    try {
      DigestRenderer.Rendered digest =
          renderer.render(postings, settings.subjectPrefix(), heldBack.size());
      MimeMessage message = mailSender.createMimeMessage();
      MimeMessageHelper helper =
          new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
      helper.setFrom(settings.from());
      helper.setTo(settings.to());
      helper.setSubject(digest.subject());
      helper.setText(digest.text(), digest.html());
      mailSender.send(message);
      log.info(
          "Sent digest with {} postings to {} ({} held back by the cap of {})",
          postings.size(),
          settings.to(),
          heldBack.size(),
          (Object) cap);
      outcome = DeliveryResult.delivered();
    } catch (MailException | MessagingException e) {
      log.warn("Digest email could not be sent; {} rows stay pending", sendable.size(), e);
      outcome = DeliveryResult.retry("SMTP delivery failed: " + rootMessage(e));
    }
    for (OutboxEntry entry : included) {
      results.put(entry.id(), outcome);
    }
    for (OutboxEntry entry : heldBack) {
      results.put(
          entry.id(),
          outcome instanceof DeliveryResult.Delivered
              ? DeliveryResult.suppressed(
                  "Held back by digest cap (" + cap + " most recent); not sent")
              : outcome);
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
