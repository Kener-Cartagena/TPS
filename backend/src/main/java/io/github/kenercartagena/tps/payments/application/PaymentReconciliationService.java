package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.payments.PaymentReconciliation;
import io.github.kenercartagena.tps.payments.ReconcilablePayment;
import io.github.kenercartagena.tps.payments.StatementOutcome;
import io.github.kenercartagena.tps.payments.domain.Payment;
import io.github.kenercartagena.tps.payments.domain.PaymentRepository;
import io.github.kenercartagena.tps.payments.domain.PaymentsErrorCode;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.shared.error.ResourceNotFoundException;
import io.github.kenercartagena.tps.transactions.PaymentTransaction;
import io.github.kenercartagena.tps.transactions.PaymentTransactions;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link PaymentReconciliation}. Settling a payment from a statement
 * locks in the global order, like an answer of the provider ({@code PaymentOutcomes}): the
 * account and the transaction first (through the transactions module), then the payment.
 */
@Service
class PaymentReconciliationService implements PaymentReconciliation {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationService.class);

    private final PaymentRepository payments;
    private final PaymentTransactions transactions;
    private final PaymentProvider provider;
    private final Clock clock;

    PaymentReconciliationService(PaymentRepository payments, PaymentTransactions transactions,
            PaymentProvider provider, Clock clock) {
        this.payments = payments;
        this.transactions = transactions;
        this.provider = provider;
        this.clock = clock;
    }

    @Override
    public String provider() {
        return provider.name();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReconcilablePayment> sentBetween(Instant from, Instant to) {
        return withTransactions(payments.findSentBetween(provider.name(), from, to));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReconcilablePayment> findAll(Collection<UUID> paymentIds) {
        return withTransactions(payments.findAllById(paymentIds));
    }

    @Override
    @Transactional
    public ReconcilablePayment applyStatement(UUID paymentId, StatementOutcome outcome,
            @Nullable String providerPaymentId, @Nullable String reasonCode, @Nullable UUID actorId) {
        if (!payments.existsById(paymentId)) {
            throw notFound(paymentId);
        }
        PaymentTransaction current = transactions.lock(paymentId);
        if (current.status() != TransactionStatus.PENDING) {
            // Settled meanwhile (an answer to a call, another reconciliation): left as it is.
            return view(current, payments.lockById(paymentId).orElseThrow(() -> notFound(paymentId)));
        }
        String reason = reasonCode == null ? "." : ": " + reasonCode;
        PaymentTransaction transaction = switch (outcome) {
            case APPROVED -> transactions.complete(paymentId, actorId);
            case DECLINED -> transactions.decline(paymentId, PaymentsErrorCode.PAYMENT_DECLINED,
                    "The provider declined the payment, according to its statement" + reason, actorId);
            case FAILED -> transactions.fail(paymentId, PaymentsErrorCode.PAYMENT_PROVIDER_FAILED,
                    "The provider did not process the payment, according to its statement" + reason, actorId);
        };
        Payment payment = payments.lockById(paymentId).orElseThrow(() -> notFound(paymentId));
        payment.settleFromStatement(providerPaymentId, outcome == StatementOutcome.APPROVED ? null : reasonCode,
                clock.instant());
        log.atInfo().setMessage("Payment {} settled from the provider's statement: {}, payment is {}")
                .addArgument(paymentId).addArgument(outcome).addArgument(transaction.status())
                .addKeyValue("event", "payment.settled_from_statement")
                .addKeyValue("paymentId", paymentId)
                .log();
        return view(transaction, payment);
    }

    @Override
    @Transactional
    public ReconcilablePayment releaseUnprocessed(UUID paymentId, String reason, UUID actorId) {
        if (!payments.existsById(paymentId)) {
            throw notFound(paymentId);
        }
        PaymentTransaction current = transactions.lock(paymentId);
        Payment payment = payments.lockById(paymentId).orElseThrow(() -> notFound(paymentId));
        if (current.status() != TransactionStatus.PENDING || !payment.isRetriesExhausted()) {
            throw new BusinessRuleViolationException(PaymentsErrorCode.PAYMENT_NOT_RELEASABLE,
                    "Only a pending payment whose retries ran out can be released; this one is %s%s."
                            .formatted(current.status(), current.status() == TransactionStatus.PENDING
                                    ? " and the provider is still being asked" : ""));
        }
        PaymentTransaction failed = transactions.fail(paymentId, PaymentsErrorCode.PAYMENT_NOT_PROCESSED,
                "The provider never processed the payment, confirmed by reconciliation: " + reason, actorId);
        payment.finish(clock.instant());
        log.atWarn().setMessage("Payment {} released by {}: the provider never processed it")
                .addArgument(paymentId).addArgument(actorId)
                .addKeyValue("event", "payment.released_unprocessed")
                .addKeyValue("paymentId", paymentId)
                .log();
        return view(failed, payment);
    }

    private List<ReconcilablePayment> withTransactions(List<Payment> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, Payment> byId = found.stream()
                .collect(Collectors.toMap(Payment::getTransactionId, Function.identity()));
        return transactions.getAll(byId.keySet()).stream()
                .map(transaction -> view(transaction, byId.get(transaction.id())))
                .toList();
    }

    private static ReconcilablePayment view(PaymentTransaction transaction, Payment payment) {
        return new ReconcilablePayment(transaction.id(), payment.getProvider(), transaction.status(),
                new BigDecimal(transaction.amount()), transaction.currency(), transaction.rejectionCode(),
                payment.getProviderReference(), payment.getAttempts(), payment.isRetriesExhausted(),
                payment.getCreatedAt());
    }

    private static ResourceNotFoundException notFound(UUID paymentId) {
        return new ResourceNotFoundException(PaymentsErrorCode.PAYMENT_NOT_FOUND,
                "Payment '%s' was not found.".formatted(paymentId));
    }
}
