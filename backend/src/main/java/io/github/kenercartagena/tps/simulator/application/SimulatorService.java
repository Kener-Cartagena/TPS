package io.github.kenercartagena.tps.simulator.application;

import io.github.kenercartagena.tps.simulator.domain.SimulatedPayment;
import io.github.kenercartagena.tps.simulator.domain.SimulatedPayment.CallResult;
import io.github.kenercartagena.tps.simulator.domain.SimulatedPaymentRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The simulated provider's side of a payment: records it the first time its reference is
 * seen, and answers every call as its scenario says. Idempotent by reference, like a real
 * provider: a retry is answered with the payment's current state, never paid twice.
 */
@Service
@EnableConfigurationProperties(SimulatorProperties.class)
public class SimulatorService {

    private static final Logger log = LoggerFactory.getLogger(SimulatorService.class);

    private final SimulatedPaymentRepository payments;
    private final Clock clock;

    SimulatorService(SimulatedPaymentRepository payments, Clock clock) {
        this.payments = payments;
        this.clock = clock;
    }

    /**
     * A payment request. Two calls with the same reference are answered one at a time
     * (the payment is locked); two first calls at the very same moment may make one of
     * them fail, which the client sees as a provider error and retries.
     */
    @Transactional
    public SimulatorAnswer submit(String reference, BigDecimal amount, String currency, String beneficiaryName,
            String beneficiaryAccount, @Nullable String description) {
        Instant now = clock.instant();
        SimulatedPayment payment = payments.lockByReference(reference).orElse(null);
        if (payment == null) {
            payment = payments.saveAndFlush(SimulatedPayment.receive(reference, amount, currency,
                    beneficiaryName, beneficiaryAccount, description, now));
        } else if (!payment.isSameRequest(amount, currency, beneficiaryAccount)) {
            return new SimulatorAnswer(SimulatorAnswer.Kind.CONFLICT, payment);
        }
        CallResult result = payment.call(now);
        log.info("Simulated provider: payment {} call {} ({}) -> {} {}", reference, payment.getCalls(),
                payment.getScenario(), result, payment.getStatus());
        return new SimulatorAnswer(switch (result) {
            case ANSWER -> SimulatorAnswer.Kind.ANSWER;
            case LATE_ANSWER -> SimulatorAnswer.Kind.LATE_ANSWER;
            case UNAVAILABLE -> SimulatorAnswer.Kind.UNAVAILABLE;
            case REFUSED -> SimulatorAnswer.Kind.REFUSED;
        }, payment);
    }

    /**
     * How the provider answers a call, and the payment it is about.
     *
     * @param kind    {@code CONFLICT}: the reference is already used by a different payment
     */
    public record SimulatorAnswer(Kind kind, SimulatedPayment payment) {

        public SimulatorAnswer {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(payment, "payment");
        }

        public enum Kind {
            ANSWER, LATE_ANSWER, UNAVAILABLE, REFUSED, CONFLICT
        }
    }
}
