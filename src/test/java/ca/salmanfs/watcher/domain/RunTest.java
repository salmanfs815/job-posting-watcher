package ca.salmanfs.watcher.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RunTest {

  private static final Instant START = Instant.parse("2026-11-09T12:00:00Z");
  private static final Instant END = START.plusSeconds(5);

  private final Run started = Run.started(UUID.randomUUID(), START, "once");

  @Test
  void accumulatesCountsAndSucceeds() {
    Run run =
        started
            .withTargetSucceeded(2, 1, 0)
            .withTargetSucceeded(1, 0, 3)
            .withDispatch(4, 0)
            .finished(END, false);

    assertThat(run.targetsAttempted()).isEqualTo(2);
    assertThat(run.targetsSucceeded()).isEqualTo(2);
    assertThat(run.postingsCreated()).isEqualTo(3);
    assertThat(run.postingsUpdated()).isEqualTo(1);
    assertThat(run.postingsClosed()).isEqualTo(3);
    assertThat(run.outboxDelivered()).isEqualTo(4);
    assertThat(run.finishedAt()).isEqualTo(END);
    assertThat(run.status()).isEqualTo(RunStatus.SUCCEEDED);
  }

  @Test
  void someFailedTargetsMakeItPartial() {
    Run run = started.withTargetSucceeded(0, 0, 0).withTargetFailed().finished(END, false);

    assertThat(run.targetsFailed()).isEqualTo(1);
    assertThat(run.status()).isEqualTo(RunStatus.PARTIAL);
  }

  @Test
  void permanentlyFailedDeliveriesMakeItPartial() {
    Run run = started.withTargetSucceeded(1, 0, 0).withDispatch(0, 1).finished(END, false);

    assertThat(run.status()).isEqualTo(RunStatus.PARTIAL);
  }

  @Test
  void allTargetsFailingOrAFatalErrorFailsIt() {
    assertThat(started.withTargetFailed().finished(END, false).status())
        .isEqualTo(RunStatus.FAILED);
    assertThat(started.finished(END, true).status()).isEqualTo(RunStatus.FAILED);
  }

  @Test
  void noTargetsIsNotAFailure() {
    assertThat(started.finished(END, false).status()).isEqualTo(RunStatus.SUCCEEDED);
  }

  @Test
  void skippedRunIsClosedImmediately() {
    Run skipped = Run.skipped(UUID.randomUUID(), START, "scheduled");
    assertThat(skipped.status()).isEqualTo(RunStatus.SKIPPED);
    assertThat(skipped.finishedAt()).isEqualTo(START);
  }
}
