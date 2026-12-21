package ca.salmanfs.watcher.adapters.sources.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC-SHA256 request signing for the assistant's internal API (ADR 0007): headers {@code
 * X-Watcher-Timestamp} (Unix seconds) and {@code X-Watcher-Signature} (hex) over {@code timestamp +
 * "\n" + method + "\n" + path + "\n" + sha256_hex(body)}. The assistant rejects requests older than
 * five minutes.
 */
public final class HmacSigner {

  private final byte[] secret;

  public HmacSigner(String secret) {
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
  }

  public record Signed(String timestamp, String signature) {}

  public Signed sign(String method, String path, byte[] body, Instant now) {
    String timestamp = Long.toString(now.getEpochSecond());
    String canonical =
        timestamp
            + "\n"
            + method
            + "\n"
            + path
            + "\n"
            + sha256Hex(body == null ? new byte[0] : body);
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret, "HmacSHA256"));
      String signature =
          HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
      return new Signed(timestamp, signature);
    } catch (Exception e) {
      throw new IllegalStateException("Cannot sign assistant request", e);
    }
  }

  static String sha256Hex(byte[] body) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
    } catch (Exception e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
