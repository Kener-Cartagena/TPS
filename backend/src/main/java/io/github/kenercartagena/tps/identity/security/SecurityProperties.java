package io.github.kenercartagena.tps.identity.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Security settings ({@code tps.security.*}). Validated at startup: a missing or invalid
 * value stops the application instead of running insecurely.
 *
 * <p>Property names avoid dashes so their environment variable form is obvious, e.g.
 * {@code tps.security.jwt.secret} ↔ {@code TPS_SECURITY_JWT_SECRET}.
 */
@ConfigurationProperties("tps.security")
@Validated
public record SecurityProperties(
        @Valid @NotNull Jwt jwt,
        @Valid @NotNull Login login,
        @Valid @Nullable Cors cors,
        @Valid @Nullable Bootstrap bootstrap) {

    /** Without {@code tps.security.cors}, no web origin may call the API from a browser. */
    public SecurityProperties {
        cors = cors == null ? new Cors(null) : cors;
    }

    /**
     * @param secret     Base64-encoded HMAC key, at least 256 bits (32 bytes). Never commit a
     *                   real one: provide it with {@code TPS_SECURITY_JWT_SECRET}.
     * @param issuer     value of the {@code iss} claim; tokens from another issuer are rejected
     * @param expiration lifetime of an access token
     */
    public record Jwt(@NotBlank String secret, @NotBlank String issuer, @NotNull Duration expiration) {

        /** Never print the secret. */
        @Override
        public String toString() {
            return "Jwt[secret=****, issuer=%s, expiration=%s]".formatted(issuer, expiration);
        }
    }

    /**
     * @param maxAttempts consecutive failed logins that lock the account
     * @param lockout     how long the account stays locked
     * @param rateLimit   logins accepted from one client address
     */
    public record Login(@Min(1) int maxAttempts, @NotNull Duration lockout, @Valid @NotNull RateLimit rateLimit) {
    }

    /**
     * @param attempts logins (successful or not) one client address may attempt per period
     * @param period   the time in which the attempts refill completely
     */
    public record RateLimit(@Min(1) int attempts, @NotNull Duration period) {
    }

    /**
     * Web pages of other origins (the dashboard) that may call the API from a browser
     * ({@link DashboardCors}).
     *
     * @param origins exact origins, scheme and host (and port), without a path or a trailing
     *                slash, e.g. {@code https://tps-dashboard.vercel.app}; no wildcards. Empty
     *                (the default): browsers may not call the API from any other origin.
     */
    public record Cors(@Nullable List<@Pattern(regexp = ORIGIN) String> origins) {

        /** {@code http(s)://host[:port]}: nothing after the host, no {@code *}. */
        static final String ORIGIN = "https?://[A-Za-z0-9.-]+(:[0-9]{1,5})?";

        public Cors {
            origins = origins == null ? List.of() : List.copyOf(origins);
        }
    }

    /** Creates the first administrator when the database has no users at all. */
    public record Bootstrap(@Valid @Nullable Admin admin) {
    }

    /** Leave username or password empty to disable the bootstrap. */
    public record Admin(@Nullable String username, @Nullable String password,
            @Nullable String fullName) {

        boolean isConfigured() {
            return username != null && !username.isBlank() && password != null && !password.isBlank();
        }

        /** Never print the password. */
        @Override
        public String toString() {
            return "Admin[username=%s, password=****, fullName=%s]".formatted(username, fullName);
        }
    }
}
