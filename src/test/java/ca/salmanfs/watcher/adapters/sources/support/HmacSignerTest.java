package ca.salmanfs.watcher.adapters.sources.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class HmacSignerTest {

  @Test
  void signsTimestampMethodPathAndBodyHash() {
    // Vector computed independently (Python hmac/hashlib) for the contract's canonical string.
    HmacSigner.Signed signed =
        new HmacSigner("test-secret")
            .sign(
                "POST",
                "/internal/postings:batch",
                "{\"events\":[]}".getBytes(StandardCharsets.UTF_8),
                Instant.ofEpochSecond(1_700_000_000L));
    assertThat(signed.timestamp()).isEqualTo("1700000000");
    assertThat(signed.signature())
        .isEqualTo("229c85aeff0db2ddc474a317f8002dabca24293a3ffe629e49cd0848b3153244");
  }

  @Test
  void emptyBodyHashesAsEmptyString() {
    assertThat(HmacSigner.sha256Hex(new byte[0]))
        .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
  }
}
