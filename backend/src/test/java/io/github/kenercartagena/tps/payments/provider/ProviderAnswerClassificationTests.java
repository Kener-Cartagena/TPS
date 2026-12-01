package io.github.kenercartagena.tps.payments.provider;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.payments.application.ProviderAnswer;
import io.github.kenercartagena.tps.payments.domain.AttemptOutcome;
import io.github.kenercartagena.tps.payments.provider.HttpPaymentProvider.ProviderResponseBody;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatusCode;

/**
 * How every answer of the provider is classified. The rule behind it: only an answer that
 * proves the provider did not process the payment may release its money ({@code FAILED},
 * {@code DECLINED}); anything uncertain is {@code UNKNOWN}, and the payment is asked again.
 */
class ProviderAnswerClassificationTests {

    @Test
    void theProvidersOwnStatusIsKept() {
        assertThat(classify(200, payment("APPROVED", null))).isEqualTo(ProviderAnswer.approved("pay-1", 200));
        assertThat(classify(200, payment("PENDING", null))).isEqualTo(ProviderAnswer.pending("pay-1", 200));

        ProviderAnswer declined = classify(200, payment("DECLINED", "BENEFICIARY_ACCOUNT_CLOSED"));
        assertThat(declined.outcome()).isEqualTo(AttemptOutcome.DECLINED);
        assertThat(declined.code()).isEqualTo("BENEFICIARY_ACCOUNT_CLOSED");
        assertThat(declined.providerReference()).isEqualTo("pay-1");
    }

    @Test
    void aRefusedRequestFailsForGood() {
        ProviderAnswer answer = classify(422, error("UNSUPPORTED_BENEFICIARY_BANK"));

        assertThat(answer.outcome()).isEqualTo(AttemptOutcome.FAILED);
        assertThat(answer.code()).isEqualTo("UNSUPPORTED_BENEFICIARY_BANK");
        assertThat(answer.httpStatus()).isEqualTo(422);
        assertThat(classify(400, null).code()).isEqualTo("HTTP_400");
    }

    /** Temporary errors, conflicts and refused credentials: the payment may still go through. */
    @ParameterizedTest
    @ValueSource(ints = {401, 403, 408, 409, 425, 429, 500, 502, 503, 504})
    void anUncertainAnswerIsUnknown(int status) {
        ProviderAnswer answer = classify(status, error("ANY"));

        assertThat(answer.outcome()).isEqualTo(AttemptOutcome.UNKNOWN);
        assertThat(answer.httpStatus()).isEqualTo(status);
    }

    @Test
    void aSuccessWithoutAUsableStatusIsUnknown() {
        assertThat(classify(200, null).outcome()).isEqualTo(AttemptOutcome.UNKNOWN);
        assertThat(classify(200, payment("SETTLED", null)).outcome()).isEqualTo(AttemptOutcome.UNKNOWN);
        assertThat(classify(200, new ProviderResponseBody(null, "APPROVED", null, null, null)).outcome())
                .as("an approval without the provider's id").isEqualTo(AttemptOutcome.UNKNOWN);
    }

    private static ProviderAnswer classify(int status, ProviderResponseBody body) {
        return HttpPaymentProvider.classify(HttpStatusCode.valueOf(status), body);
    }

    private static ProviderResponseBody payment(String status, String reasonCode) {
        return new ProviderResponseBody("pay-1", status, reasonCode, null, null);
    }

    private static ProviderResponseBody error(String code) {
        return new ProviderResponseBody(null, null, null, code, "An error.");
    }
}
