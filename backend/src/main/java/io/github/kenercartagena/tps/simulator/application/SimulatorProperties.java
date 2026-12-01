package io.github.kenercartagena.tps.simulator.application;

import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration of the simulated provider ({@code tps.simulator.*}).
 *
 * @param apiKey     the key its clients must present ({@code X-Api-Key}); required (from
 *                   {@code TPS_SIMULATOR_API_KEY})
 * @param lateAnswer how long a late answer takes (scenario {@code ...9003}): longer than
 *                   the client's read timeout, so the client gives up first
 */
@ConfigurationProperties("tps.simulator")
public record SimulatorProperties(@Nullable String apiKey, @DefaultValue("5s") Duration lateAnswer) {

    public SimulatorProperties {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("tps.simulator.api-key is required (TPS_SIMULATOR_API_KEY)");
        }
        Objects.requireNonNull(lateAnswer, "lateAnswer");
    }
}
