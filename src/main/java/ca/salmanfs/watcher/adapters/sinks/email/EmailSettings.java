package ca.salmanfs.watcher.adapters.sinks.email;

/**
 * Addressing of the digest email. SMTP connection settings live in {@code spring.mail.*}.
 *
 * @param subjectPrefix put in front of every subject so the digest is easy to filter
 * @param digestCap most postings one digest contains; older pending postings are suppressed
 */
public record EmailSettings(String from, String to, String subjectPrefix, int digestCap) {

  public EmailSettings(String from, String to, String subjectPrefix) {
    this(from, to, subjectPrefix, 10);
  }
}
