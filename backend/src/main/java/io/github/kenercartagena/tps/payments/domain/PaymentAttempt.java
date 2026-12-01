package io.github.kenercartagena.tps.payments.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

/**
 * One call to the provider for a payment: when, how long it took, and what it answered.
 * The trace of every payment, for operators and for reconciliation. Immutable, in Java
 * and in the database (trigger).
 */
@Entity
@Table(name = "payment_attempts")
@Immutable
public class PaymentAttempt {

    public static final int MAX_CODE_LENGTH = 50;
    public static final int MAX_DETAIL_LENGTH = 255;

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false)
    private UUID transactionId;

    /** 1 for the first call of the payment, then 2, 3, ... */
    @Column(nullable = false)
    private int attemptNumber;

    @Column(nullable = false)
    private Instant startedAt;

    @Column(nullable = false)
    private long durationMs;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AttemptOutcome outcome;

    /** HTTP status of the provider's answer; {@code null} if there was none (timeout, connection error). */
    private @Nullable Integer httpStatus;

    /** The provider's reason (decline, failure), or why there was no answer (e.g. {@code TIMEOUT}). */
    @Column(length = MAX_CODE_LENGTH)
    private @Nullable String code;

    @Column(length = MAX_DETAIL_LENGTH)
    private @Nullable String detail;

    /** For JPA only. */
    protected PaymentAttempt() {
    }

    private PaymentAttempt(UUID transactionId, int attemptNumber, Instant startedAt, Duration duration,
            AttemptOutcome outcome, @Nullable Integer httpStatus, @Nullable String code,
            @Nullable String detail) {
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("Attempts are numbered from 1");
        }
        this.transactionId = Objects.requireNonNull(transactionId, "transactionId");
        this.attemptNumber = attemptNumber;
        this.startedAt = Objects.requireNonNull(startedAt, "startedAt");
        this.durationMs = Math.max(0, duration.toMillis());
        this.outcome = Objects.requireNonNull(outcome, "outcome");
        this.httpStatus = httpStatus;
        this.code = truncate(code, MAX_CODE_LENGTH);
        this.detail = truncate(detail, MAX_DETAIL_LENGTH);
    }

    public static PaymentAttempt of(UUID transactionId, int attemptNumber, Instant startedAt,
            Duration duration, AttemptOutcome outcome, @Nullable Integer httpStatus,
            @Nullable String code, @Nullable String detail) {
        return new PaymentAttempt(transactionId, attemptNumber, startedAt, duration, outcome, httpStatus,
                code, detail);
    }

    private static @Nullable String truncate(@Nullable String text, int maxLength) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String stripped = text.strip();
        return stripped.length() <= maxLength ? stripped : stripped.substring(0, maxLength);
    }

    public UUID getId() {
        return id;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public AttemptOutcome getOutcome() {
        return outcome;
    }

    public @Nullable Integer getHttpStatus() {
        return httpStatus;
    }

    public @Nullable String getCode() {
        return code;
    }

    public @Nullable String getDetail() {
        return detail;
    }
}
