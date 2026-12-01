package io.github.kenercartagena.tps.payments.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.random.RandomGenerator;
import org.jspecify.annotations.Nullable;

/**
 * When to ask the provider again after an answer that is not final ({@code PENDING} or
 * {@code UNKNOWN}): exponential backoff with jitter, and a limit.
 *
 * <ul>
 *   <li><strong>Exponential</strong>: the wait doubles after each attempt (1s, 2s, 4s,
 *       ...), up to {@code maxDelay}, so a provider in trouble is not flooded.</li>
 *   <li><strong>Jitter</strong>: each wait is a random value between half of it and all
 *       of it ("equal jitter"), so many payments that failed at the same moment are not
 *       retried at the same moment.</li>
 *   <li><strong>Limit</strong>: after {@code maxAttempts} calls there is no next attempt.
 *       The payment stays {@code PENDING}, with its money on hold, until someone resolves
 *       it: giving up must never release money that may have been paid.</li>
 * </ul>
 */
public final class RetryPolicy {

    private final Duration initialDelay;
    private final Duration maxDelay;
    private final int maxAttempts;
    private final RandomGenerator random;

    public RetryPolicy(Duration initialDelay, Duration maxDelay, int maxAttempts, RandomGenerator random) {
        this.initialDelay = Objects.requireNonNull(initialDelay, "initialDelay");
        this.maxDelay = Objects.requireNonNull(maxDelay, "maxDelay");
        this.maxAttempts = maxAttempts;
        this.random = Objects.requireNonNull(random, "random");
    }

    public static RetryPolicy of(PaymentProperties.Retry retry) {
        return new RetryPolicy(retry.initialDelay(), retry.maxDelay(), retry.maxAttempts(),
                RandomGenerator.getDefault());
    }

    /**
     * @param attempts how many calls were made so far (at least 1)
     * @return when to call again, or {@code null} if no attempts are left
     */
    public @Nullable Instant nextAttempt(int attempts, Instant now) {
        if (attempts < 1) {
            throw new IllegalArgumentException("At least one attempt was made");
        }
        if (attempts >= maxAttempts) {
            return null;
        }
        long delay = backoff(attempts).toMillis();
        long half = delay / 2;
        return now.plusMillis(half + random.nextLong(delay - half + 1));
    }

    /** The wait before attempt {@code attempts + 1}, before jitter. */
    Duration backoff(int attempts) {
        // initialDelay * 2^(attempts - 1), without overflowing: stop doubling at the cap.
        Duration delay = initialDelay;
        for (int i = 1; i < attempts && delay.compareTo(maxDelay) < 0; i++) {
            delay = delay.multipliedBy(2);
        }
        return delay.compareTo(maxDelay) < 0 ? delay : maxDelay;
    }

    public int maxAttempts() {
        return maxAttempts;
    }
}
