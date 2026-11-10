package ca.salmanfs.watcher.adapters.sinks.email;

/**
 * Addressing of the digest email. SMTP connection settings live in {@code spring.mail.*}.
 *
 * @param subjectPrefix put in front of every subject so the digest is easy to filter
 */
public record EmailSettings(String from, String to, String subjectPrefix) {}
