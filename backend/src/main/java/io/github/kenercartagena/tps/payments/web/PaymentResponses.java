package io.github.kenercartagena.tps.payments.web;

import io.github.kenercartagena.tps.payments.application.PaymentOutcome;
import io.github.kenercartagena.tps.payments.application.PaymentView;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.shared.error.ErrorCode;
import io.github.kenercartagena.tps.shared.error.ExternalServiceException;
import io.github.kenercartagena.tps.shared.error.TpsException;
import io.github.kenercartagena.tps.shared.web.ApiPaths;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.Objects;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Turns the outcome of a payment into its HTTP response, the same way for a new request
 * and for a retry:
 *
 * <ul>
 *   <li>{@code COMPLETED}: {@code 201 Created}, the payment, and its {@code Location};</li>
 *   <li>{@code PENDING}: {@code 202 Accepted}: the amount is on hold and the provider has
 *       not given its final answer yet; follow the {@code Location};</li>
 *   <li>{@code REJECTED}: {@code 422} Problem Details with the code (a rule such as
 *       {@code INSUFFICIENT_FUNDS}, or {@code PAYMENT_DECLINED} by the provider), the
 *       {@code transactionId} and, if the provider gave one, its {@code providerCode};</li>
 *   <li>{@code FAILED}: {@code 502} Problem Details, {@code PAYMENT_PROVIDER_FAILED}, with
 *       the same members;</li>
 *   <li>a retry gets the same response for the payment's current state, plus
 *       {@value #REPLAYED_HEADER}{@code : true}.</li>
 * </ul>
 */
final class PaymentResponses {

    /** Response header that marks the answer to a retried request. */
    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private PaymentResponses() {
    }

    static ResponseEntity<PaymentView> of(PaymentOutcome outcome, HttpServletResponse response) {
        PaymentView payment = outcome.payment();
        if (outcome.replayed()) {
            // On the servlet response, so it is also sent with an error response.
            response.setHeader(REPLAYED_HEADER, "true");
        }
        return switch (payment.status()) {
            case COMPLETED -> ResponseEntity.created(locationOf(payment)).body(payment);
            case PENDING -> ResponseEntity.accepted().location(locationOf(payment)).body(payment);
            case REJECTED -> throw withDetails(new BusinessRuleViolationException(storedCode(payment),
                    Objects.requireNonNull(payment.rejectionDetail())), payment);
            case FAILED -> throw withDetails(new ExternalServiceException(storedCode(payment),
                    Objects.requireNonNull(payment.rejectionDetail())), payment);
            case CREATED, PROCESSING, REVERSED -> throw new IllegalStateException(
                    "A payment cannot be " + payment.status() + " once recorded");
        };
    }

    private static TpsException withDetails(TpsException ex, PaymentView payment) {
        ex.withProperty("transactionId", payment.id());
        if (payment.providerCode() != null) {
            ex.withProperty("providerCode", payment.providerCode());
        }
        return ex;
    }

    private static URI locationOf(PaymentView payment) {
        return ServletUriComponentsBuilder.fromCurrentContextPath()
                .path(ApiPaths.API_V1 + "/payments/{paymentId}")
                .buildAndExpand(payment.id()).toUri();
    }

    private static ErrorCode storedCode(PaymentView payment) {
        return new StoredErrorCode(Objects.requireNonNull(payment.rejectionCode()));
    }

    /** The code a payment stored, which may come from another module (e.g. {@code INSUFFICIENT_FUNDS}). */
    private record StoredErrorCode(String code) implements ErrorCode {
    }
}
