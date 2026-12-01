package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.payments.domain.AttemptOutcome;
import io.github.kenercartagena.tps.payments.domain.PaymentAttempt;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One call to the provider for a payment.
 *
 * @param attemptNumber 1 for the first call, then 2, 3, ...
 * @param durationMs    how long the call took, in milliseconds
 * @param httpStatus    HTTP status of the provider's answer; {@code null} if there was none
 * @param code          the provider's reason, or why there was no answer (e.g. {@code TIMEOUT})
 */
public record PaymentAttemptView(
        int attemptNumber,
        Instant startedAt,
        long durationMs,
        AttemptOutcome outcome,
        @Nullable Integer httpStatus,
        @Nullable String code,
        @Nullable String detail) {

    static PaymentAttemptView of(PaymentAttempt attempt) {
        return new PaymentAttemptView(attempt.getAttemptNumber(), attempt.getStartedAt(),
                attempt.getDurationMs(), attempt.getOutcome(), attempt.getHttpStatus(), attempt.getCode(),
                attempt.getDetail());
    }
}
