package io.github.kenercartagena.tps.simulator.web;

import io.github.kenercartagena.tps.simulator.application.SimulatorProperties;
import io.github.kenercartagena.tps.simulator.application.SimulatorService;
import io.github.kenercartagena.tps.simulator.application.SimulatorService.SimulatorAnswer;
import io.github.kenercartagena.tps.simulator.domain.SimulatedPayment;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The simulated provider's HTTP API: {@code POST /simulator/v1/payments}. Outside the TPS
 * API on purpose (not under {@code /api}, not in its OpenAPI document): it plays a system
 * TPS calls, not one TPS offers. Requires its own API key ({@link SimulatorSecurityConfiguration}).
 *
 * <ul>
 *   <li>{@code 200} with the payment: {@code paymentId}, {@code status} ({@code APPROVED},
 *       {@code DECLINED}, {@code PENDING}), {@code reasonCode} for a decline;</li>
 *   <li>{@code 422} {@code {code, message}}: the request is refused, never processed;</li>
 *   <li>{@code 409}: the reference was already used for a different payment;</li>
 *   <li>{@code 503}: unavailable, nothing processed: try again.</li>
 * </ul>
 */
@RestController
@RequestMapping(SimulatorController.BASE_PATH)
class SimulatorController {

    static final String BASE_PATH = "/simulator/v1";

    private final SimulatorService simulator;
    private final Duration lateAnswer;

    SimulatorController(SimulatorService simulator, SimulatorProperties properties) {
        this.simulator = simulator;
        this.lateAnswer = properties.lateAnswer();
    }

    @PostMapping("/payments")
    ResponseEntity<Object> pay(@Valid @RequestBody PaymentBody body) throws InterruptedException {
        SimulatorAnswer answer = simulator.submit(body.reference(), body.amount(), body.currency(),
                body.beneficiaryName(), body.beneficiaryAccount(), body.description());
        SimulatedPayment payment = answer.payment();
        return switch (answer.kind()) {
            case ANSWER -> ResponseEntity.ok(PaymentAnswer.of(payment));
            case LATE_ANSWER -> {
                // Already recorded (committed): only the answer is late, as when a real
                // provider processes a payment but the response is lost or too slow.
                Thread.sleep(lateAnswer);
                yield ResponseEntity.ok(PaymentAnswer.of(payment));
            }
            case UNAVAILABLE -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorAnswer("TEMPORARILY_UNAVAILABLE", "The provider is unavailable. Try again later."));
            case REFUSED -> ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                    .body(new ErrorAnswer(payment.getReasonCode(), "The beneficiary's bank is not supported."));
            case CONFLICT -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorAnswer("REFERENCE_ALREADY_USED",
                            "This reference was already used for a different payment."));
        };
    }

    /** A payment request. */
    record PaymentBody(
            @NotBlank @Size(max = 64) String reference,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
            @NotBlank @Size(max = 100) String beneficiaryName,
            @NotNull @Pattern(regexp = "^[A-Z0-9]{4,34}$") String beneficiaryAccount,
            @Nullable @Size(max = 200) String description) {
    }

    /** The payment, as the provider answers it. */
    record PaymentAnswer(UUID paymentId, String reference, @Nullable String status, @Nullable String reasonCode,
            @Nullable String message) {

        static PaymentAnswer of(SimulatedPayment payment) {
            String status = payment.getStatus() == null ? null : payment.getStatus().name();
            String message = payment.getReasonCode() == null ? null : "The beneficiary account is closed.";
            return new PaymentAnswer(payment.getPaymentId(), payment.getReference(), status,
                    payment.getReasonCode(), message);
        }
    }

    /** An error, as the provider answers it. */
    record ErrorAnswer(@Nullable String code, String message) {
    }
}
