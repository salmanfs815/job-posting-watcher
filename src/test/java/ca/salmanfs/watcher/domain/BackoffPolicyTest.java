package ca.salmanfs.watcher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BackoffPolicyTest {

  private final BackoffPolicy policy =
      new BackoffPolicy(Duration.ofSeconds(30), Duration.ofHours(1), 8, 0.2);

  @ParameterizedTest(name = "after {0} previous attempts: {1}s")
  @CsvSource({"0, 30", "1, 60", "2, 120", "3, 240", "6, 1920", "7, 3600", "40, 3600", "100, 3600"})
  void doublesUpToTheCapWithoutJitter(int previousAttempts, long expectedSeconds) {
    assertThat(policy.delayAfter(previousAttempts, 0.0))
        .isEqualTo(Duration.ofSeconds(expectedSeconds));
  }

  @Test
  void addsProportionalJitter() {
    assertThat(policy.delayAfter(0, 0.5)).isEqualTo(Duration.ofSeconds(33));
    assertThat(policy.delayAfter(7, 0.999)).isLessThan(Duration.ofSeconds(3600 + 720));
    // Out-of-range random input is clamped.
    assertThat(policy.delayAfter(0, 7.0)).isEqualTo(Duration.ofSeconds(36));
  }

  @Test
  void exhaustedAfterMaxAttempts() {
    assertThat(policy.exhausted(7)).isFalse();
    assertThat(policy.exhausted(8)).isTrue();
  }

  @Test
  void rejectsInvalidSettings() {
    assertThatThrownBy(() -> new BackoffPolicy(Duration.ZERO, Duration.ofHours(1), 8, 0.2))
        .hasMessageContaining("base");
    assertThatThrownBy(() -> new BackoffPolicy(Duration.ofHours(2), Duration.ofHours(1), 8, 0.2))
        .hasMessageContaining("cap");
    assertThatThrownBy(() -> new BackoffPolicy(Duration.ofSeconds(1), Duration.ofHours(1), 0, 0.2))
        .hasMessageContaining("maxAttempts");
    assertThatThrownBy(() -> new BackoffPolicy(Duration.ofSeconds(1), Duration.ofHours(1), 1, 2))
        .hasMessageContaining("jitterFactor");
    assertThatThrownBy(() -> policy.delayAfter(-1, 0)).isInstanceOf(IllegalArgumentException.class);
  }
}
