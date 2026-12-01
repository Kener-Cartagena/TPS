package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.payments.domain.AttemptOutcome;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What one call to the provider answered, already classified by the adapter.
 *
 * @param providerReference the provider's id of the payment, if it answered with one
 * @param code              the provider's reason of a decline or a failure, or why there
 *                          was no usable answer (e.g. {@code TIMEOUT})
 * @param message           a readable explanation, if any
 * @param httpStatus        the HTTP status of the answer; {@code null} if there was none
 */
public record ProviderAnswer(
        AttemptOutcome outcome,
        @Nullable String providerReference,
        @Nullable String code,
        @Nullable String message,
        @Nullable Integer httpStatus) {

    public ProviderAnswer {
        Objects.requireNonNull(outcome, "outcome");
        if ((outcome == AttemptOutcome.DECLINED || outcome == AttemptOutcome.FAILED
                || outcome == AttemptOutcome.UNKNOWN) && code == null) {
            throw new IllegalArgumentException("A " + outcome + " answer has a code");
        }
    }

    public static ProviderAnswer approved(String providerReference, int httpStatus) {
        return new ProviderAnswer(AttemptOutcome.APPROVED, providerReference, null, null, httpStatus);
    }

    public static ProviderAnswer declined(@Nullable String providerReference, String code,
            @Nullable String message, int httpStatus) {
        return new ProviderAnswer(AttemptOutcome.DECLINED, providerReference, code, message, httpStatus);
    }

    public static ProviderAnswer pending(@Nullable String providerReference, int httpStatus) {
        return new ProviderAnswer(AttemptOutcome.PENDING, providerReference, null, null, httpStatus);
    }

    public static ProviderAnswer failed(String code, @Nullable String message, int httpStatus) {
        return new ProviderAnswer(AttemptOutcome.FAILED, null, code, message, httpStatus);
    }

    public static ProviderAnswer unknown(String code, @Nullable String message, @Nullable Integer httpStatus) {
        return new ProviderAnswer(AttemptOutcome.UNKNOWN, null, code, message, httpStatus);
    }
}
