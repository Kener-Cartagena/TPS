package io.github.kenercartagena.tps.payments.application;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration of payments ({@code tps.payments.*}).
 *
 * @param attemptLease how long a payment is reserved for whoever is calling the provider
 *                     for it (the request that created it, or the worker): nobody else
 *                     calls the provider for it meanwhile. Longer than a whole call
 *                     (connect plus read timeout); if no answer is recorded by then (e.g.
 *                     the application stopped), the worker takes it again
 */
@ConfigurationProperties("tps.payments")
public record PaymentProperties(
        @DefaultValue Provider provider,
        @DefaultValue Retry retry,
        @DefaultValue Worker worker,
        @DefaultValue("30s") Duration attemptLease) {

    public PaymentProperties {
        Objects.requireNonNull(attemptLease, "attemptLease");
        if (attemptLease.compareTo(provider.connectTimeout().plus(provider.readTimeout())) <= 0) {
            throw new IllegalArgumentException(
                    "tps.payments.attempt-lease must be longer than the provider's connect plus read timeout");
        }
    }

    /**
     * The provider.
     *
     * @param baseUrl        where its API is, e.g. {@code https://provider.example/simulator/v1};
     *                       empty for the simulator inside this application
     * @param apiKey         the key TPS presents to the provider; required (from
     *                       {@code TPS_PAYMENTS_PROVIDER_API_KEY})
     * @param connectTimeout how long to wait for a connection
     * @param readTimeout    how long to wait for the answer; after that the outcome is
     *                       unknown and the payment is asked again later
     */
    public record Provider(
            @Nullable URI baseUrl,
            @Nullable String apiKey,
            @DefaultValue("1s") Duration connectTimeout,
            @DefaultValue("3s") Duration readTimeout) {

        public Provider {
            if (apiKey == null || apiKey.isBlank()) {
                throw new IllegalArgumentException(
                        "tps.payments.provider.api-key is required (TPS_PAYMENTS_PROVIDER_API_KEY)");
            }
            requirePositive(connectTimeout, "tps.payments.provider.connect-timeout");
            requirePositive(readTimeout, "tps.payments.provider.read-timeout");
        }
    }

    /**
     * When to ask the provider again after an answer that is not final: exponential
     * backoff with jitter, from {@code initialDelay} up to {@code maxDelay}, at most
     * {@code maxAttempts} calls in all.
     */
    public record Retry(
            @DefaultValue("1s") Duration initialDelay,
            @DefaultValue("5m") Duration maxDelay,
            @DefaultValue("8") int maxAttempts) {

        public Retry {
            requirePositive(initialDelay, "tps.payments.retry.initial-delay");
            if (maxDelay.compareTo(initialDelay) < 0) {
                throw new IllegalArgumentException("tps.payments.retry.max-delay must be at least the initial delay");
            }
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("tps.payments.retry.max-attempts must be at least 1");
            }
        }
    }

    /**
     * The background worker that asks the provider again.
     *
     * @param enabled   off only in tests, which run it by hand
     * @param interval  pause between two rounds
     * @param batchSize payments taken per round
     */
    public record Worker(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("1s") Duration interval,
            @DefaultValue("20") int batchSize) {

        public Worker {
            requirePositive(interval, "tps.payments.worker.interval");
            if (batchSize < 1) {
                throw new IllegalArgumentException("tps.payments.worker.batch-size must be at least 1");
            }
        }
    }

    private static void requirePositive(Duration duration, String property) {
        Objects.requireNonNull(duration, property);
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException(property + " must be positive");
        }
    }
}
