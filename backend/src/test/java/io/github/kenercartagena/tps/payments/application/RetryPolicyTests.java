package io.github.kenercartagena.tps.payments.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Random;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Exponential backoff with jitter, and a limit after which no attempt is left. */
class RetryPolicyTests {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    private final RetryPolicy policy = new RetryPolicy(Duration.ofSeconds(1), Duration.ofMinutes(5), 8,
            new Random(42));

    @Test
    void theWaitDoublesAfterEachAttemptUpToTheMaximum() {
        assertThat(policy.backoff(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(policy.backoff(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(policy.backoff(3)).isEqualTo(Duration.ofSeconds(4));
        assertThat(policy.backoff(9)).isEqualTo(Duration.ofSeconds(256));
        assertThat(policy.backoff(10)).isEqualTo(Duration.ofMinutes(5));
        assertThat(policy.backoff(1_000)).as("no overflow").isEqualTo(Duration.ofMinutes(5));
    }

    /** "Equal jitter": somewhere between half of the wait and all of it. */
    @Test
    void eachWaitIsRandomBetweenHalfOfItAndAllOfIt() {
        for (int i = 0; i < 1_000; i++) {
            Instant next = policy.nextAttempt(3, NOW);
            assertThat(next).isBetween(NOW.plusSeconds(2), NOW.plusSeconds(4));
        }
    }

    @Test
    void theJitterSpreadsRetriesThatFailedAtTheSameMoment() {
        assertThat(IntStream.range(0, 100).mapToObj(i -> policy.nextAttempt(5, NOW)).distinct())
                .hasSizeGreaterThan(50);
    }

    @Test
    void afterTheLastAttemptThereIsNoNextOne() {
        assertThat(policy.nextAttempt(7, NOW)).isNotNull();
        assertThat(policy.nextAttempt(8, NOW)).isNull();
        assertThat(policy.nextAttempt(9, NOW)).isNull();
    }

    @Test
    void aSingleAttemptPolicyNeverRetries() {
        RetryPolicy once = new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(1), 1,
                RandomGenerator.getDefault());

        assertThat(once.nextAttempt(1, NOW)).isNull();
    }

    @Test
    void atLeastOneAttemptWasMadeBeforeAskingForTheNext() {
        assertThatThrownBy(() -> policy.nextAttempt(0, NOW)).isInstanceOf(IllegalArgumentException.class);
    }
}
