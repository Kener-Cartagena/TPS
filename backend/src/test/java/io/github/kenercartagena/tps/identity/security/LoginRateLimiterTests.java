package io.github.kenercartagena.tps.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kenercartagena.tps.MutableClock;
import io.github.kenercartagena.tps.shared.error.CommonErrorCode;
import io.github.kenercartagena.tps.shared.error.TooManyRequestsException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * The login rate limit per client address: 3 attempts per minute here, so one attempt
 * comes back every 20 seconds.
 */
class LoginRateLimiterTests {

    private static final String ADDRESS = "203.0.113.7";

    private final MutableClock clock = new MutableClock();
    private final LoginRateLimiter limiter = new LoginRateLimiter(properties(3, Duration.ofMinutes(1)), clock);

    @Test
    void theAllowedAttemptsPassThenTheNextIsRefusedWithTheTimeToWait() {
        for (int i = 0; i < 3; i++) {
            assertThatCode(() -> limiter.check(ADDRESS)).doesNotThrowAnyException();
        }

        assertThatThrownBy(() -> limiter.check(ADDRESS))
                .isInstanceOfSatisfying(TooManyRequestsException.class, refused -> {
                    assertThat(refused.getErrorCode()).isEqualTo(CommonErrorCode.RATE_LIMITED);
                    assertThat(refused.getRetryAfter())
                            .isPositive()
                            .isLessThanOrEqualTo(Duration.ofSeconds(20));
                });
    }

    @Test
    void eachAddressHasItsOwnAttempts() {
        exhaust(ADDRESS);

        assertThatCode(() -> limiter.check("198.51.100.20")).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.check(ADDRESS)).isInstanceOf(TooManyRequestsException.class);
    }

    /** The bucket refills continuously: after the wait, one more attempt is accepted. */
    @Test
    void attemptsComeBackWithTime() {
        exhaust(ADDRESS);

        clock.advance(Duration.ofSeconds(21));

        assertThatCode(() -> limiter.check(ADDRESS)).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.check(ADDRESS)).isInstanceOf(TooManyRequestsException.class);
    }

    /** A refused attempt costs nothing: it does not push the next accepted one further away. */
    @Test
    void refusedAttemptsAreNotCounted() {
        exhaust(ADDRESS);
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> limiter.check(ADDRESS)).isInstanceOf(TooManyRequestsException.class);
        }

        clock.advance(Duration.ofMinutes(1).plusSeconds(1));

        for (int i = 0; i < 3; i++) {
            assertThatCode(() -> limiter.check(ADDRESS)).doesNotThrowAnyException();
        }
    }

    private void exhaust(String address) {
        for (int i = 0; i < 3; i++) {
            limiter.check(address);
        }
    }

    private static SecurityProperties properties(int attempts, Duration period) {
        return new SecurityProperties(
                new SecurityProperties.Jwt("unused", "tps", Duration.ofMinutes(30)),
                new SecurityProperties.Login(5, Duration.ofMinutes(15),
                        new SecurityProperties.RateLimit(attempts, period)),
                null, null);
    }
}
