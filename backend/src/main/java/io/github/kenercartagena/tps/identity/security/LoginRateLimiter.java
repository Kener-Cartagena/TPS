package io.github.kenercartagena.tps.identity.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import io.github.kenercartagena.tps.shared.error.CommonErrorCode;
import io.github.kenercartagena.tps.shared.error.TooManyRequestsException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Limits the logins one client address (IP) may attempt: at most
 * {@code tps.security.login.rate-limit.attempts} per {@code ...period}, successful or not.
 * One more is refused with {@code 429 RATE_LIMITED} and a {@code Retry-After}, without
 * checking the credentials.
 *
 * <p>It complements the lockout of {@link LoginAttemptTracker}, which protects one
 * <em>account</em> from many guesses; this protects the service from one <em>address</em>
 * guessing many accounts, or flooding the login (every login costs a password hash).
 *
 * <p>Each address has a token bucket (Bucket4j) that refills continuously: after a burst,
 * logins are accepted again at the allowed pace. The buckets live in memory, in a bounded
 * cache: an address that has been quiet for a whole period is forgotten (its bucket would
 * be full again anyway). With several instances of TPS, each one counts on its own.
 */
@Component
class LoginRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimiter.class);

    /** Addresses remembered at most; the least recently seen are forgotten first. */
    static final long MAX_TRACKED_ADDRESSES = 100_000;

    private final long attempts;
    private final Duration period;
    private final TimeMeter time;
    private final Cache<String, Bucket> buckets;

    LoginRateLimiter(SecurityProperties properties, Clock clock) {
        this.attempts = properties.login().rateLimit().attempts();
        this.period = properties.login().rateLimit().period();
        this.time = new ClockTimeMeter(clock);
        this.buckets = Caffeine.newBuilder()
                .maximumSize(MAX_TRACKED_ADDRESSES)
                .expireAfterAccess(period)
                .build();
    }

    /**
     * Counts one login attempt from this address.
     *
     * @throws TooManyRequestsException with {@code RATE_LIMITED} if the address has used up
     *         its attempts; nothing is counted then
     */
    void check(String clientAddress) {
        Bucket bucket = buckets.get(clientAddress, address -> newBucket());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            log.atWarn().setMessage("Login refused: too many attempts from one client address")
                    .addKeyValue("event", "login.rate_limited")
                    .addKeyValue("clientAddress", clientAddress)
                    .log();
            throw new TooManyRequestsException(CommonErrorCode.RATE_LIMITED,
                    "Too many login attempts. Try again later.",
                    Duration.ofNanos(probe.getNanosToWaitForRefill()));
        }
    }

    private Bucket newBucket() {
        return Bucket.builder()
                .addLimit(limit -> limit.capacity(attempts).refillGreedy(attempts, period))
                .withCustomTimePrecision(time)
                .build();
    }

    /** Bucket4j reads the time from the application clock, so tests can move it. */
    private record ClockTimeMeter(Clock clock) implements TimeMeter {

        @Override
        public long currentTimeNanos() {
            Instant now = clock.instant();
            return Math.addExact(Math.multiplyExact(now.getEpochSecond(), 1_000_000_000L), now.getNano());
        }

        @Override
        public boolean isWallClockBased() {
            return true;
        }
    }
}
