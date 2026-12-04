package io.github.kenercartagena.tps.simulator.application;

import io.github.kenercartagena.tps.simulator.domain.SimulatedPayment;
import io.github.kenercartagena.tps.simulator.domain.SimulatedPayment.CallResult;
import io.github.kenercartagena.tps.simulator.domain.SimulatedPaymentRepository;
import io.github.kenercartagena.tps.simulator.domain.StatementEntry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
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
 * provider: a retry is answered with the payment's current state, never paid twice. It
 * also produces the daily statement of the payments it received, which its clients
 * reconcile with their own records.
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
            case ANSWER_LOST -> SimulatorAnswer.Kind.ANSWER_LOST;
        }, payment);
    }

    /**
     * The statement of a day (UTC): every payment received that day that the provider
     * processed, in the order received. It is complete once the day is over; before, it
     * shows the day so far.
     */
    @Transactional(readOnly = true)
    public Statement statement(LocalDate date) {
        Instant from = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant now = clock.instant();
        List<StatementEntry> entries = payments.findReceivedBetween(from, to).stream()
                .flatMap(payment -> payment.statementEntries().stream())
                .toList();
        boolean complete = !now.isBefore(to);
        log.info("Simulated provider: statement of {} ({}): {} lines", date, complete ? "complete" : "so far",
                entries.size());
        return new Statement(date, complete, now, entries);
    }

    /**
     * A daily statement.
     *
     * @param complete    {@code true} once the day is over: nothing will be added to it
     * @param generatedAt when it was produced
     */
    public record Statement(LocalDate date, boolean complete, Instant generatedAt, List<StatementEntry> entries) {

        public Statement {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(generatedAt, "generatedAt");
            entries = List.copyOf(entries);
        }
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
            ANSWER, LATE_ANSWER, UNAVAILABLE, REFUSED, ANSWER_LOST, CONFLICT
        }
    }
}
