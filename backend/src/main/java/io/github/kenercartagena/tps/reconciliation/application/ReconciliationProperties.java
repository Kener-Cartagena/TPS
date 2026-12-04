package io.github.kenercartagena.tps.reconciliation.application;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.scheduling.support.CronExpression;

/**
 * Configuration of reconciliation ({@code tps.reconciliation.*}).
 *
 * @param runTimeout how long a run may stay {@code RUNNING}: after that it is taken as
 *                   abandoned (its process stopped), so the day can be reconciled again
 */
@ConfigurationProperties("tps.reconciliation")
public record ReconciliationProperties(
        @DefaultValue Provider provider,
        @DefaultValue Schedule schedule,
        @DefaultValue("10m") Duration runTimeout) {

    public ReconciliationProperties {
        requirePositive(runTimeout, "tps.reconciliation.run-timeout");
    }

    /**
     * The provider's statement API.
     *
     * @param baseUrl        where it is, e.g. {@code https://provider.example/simulator/v1};
     *                       empty for the simulator inside this application
     * @param apiKey         the key TPS presents; required (by default the payments
     *                       provider's key, {@code TPS_PAYMENTS_PROVIDER_API_KEY})
     * @param connectTimeout how long to wait for a connection
     * @param readTimeout    how long to wait for the statement
     */
    public record Provider(
            @Nullable URI baseUrl,
            @Nullable String apiKey,
            @DefaultValue("1s") Duration connectTimeout,
            @DefaultValue("10s") Duration readTimeout) {

        public Provider {
            if (apiKey == null || apiKey.isBlank()) {
                throw new IllegalArgumentException("tps.reconciliation.provider.api-key is required "
                        + "(by default, tps.payments.provider.api-key: TPS_PAYMENTS_PROVIDER_API_KEY)");
            }
            requirePositive(connectTimeout, "tps.reconciliation.provider.connect-timeout");
            requirePositive(readTimeout, "tps.reconciliation.provider.read-timeout");
        }
    }

    /**
     * The daily reconciliation of the day before.
     *
     * @param enabled off in tests, which run reconciliations through the API
     * @param cron    when it runs, in UTC (Spring cron: second minute hour day month weekday)
     */
    public record Schedule(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("0 30 0 * * *") String cron) {

        public Schedule {
            if (!CronExpression.isValidExpression(cron)) {
                throw new IllegalArgumentException("tps.reconciliation.schedule.cron is not a valid cron: " + cron);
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
