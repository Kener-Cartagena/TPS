package io.github.kenercartagena.tps.payments.application;

import io.github.kenercartagena.tps.payments.domain.Payment;
import io.github.kenercartagena.tps.payments.domain.PaymentAttemptRepository;
import io.github.kenercartagena.tps.payments.domain.PaymentRepository;
import io.github.kenercartagena.tps.payments.domain.PaymentsErrorCode;
import io.github.kenercartagena.tps.shared.error.ResourceNotFoundException;
import io.github.kenercartagena.tps.transactions.PaymentTransaction;
import io.github.kenercartagena.tps.transactions.PaymentTransactions;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only use cases: payments and their calls to the provider. */
@Service
@Transactional(readOnly = true)
public class PaymentQueries {

    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final PaymentTransactions transactions;

    PaymentQueries(PaymentRepository payments, PaymentAttemptRepository attempts,
            PaymentTransactions transactions) {
        this.payments = payments;
        this.attempts = attempts;
        this.transactions = transactions;
    }

    public PaymentView get(UUID paymentId) {
        Payment payment = payments.findById(paymentId).orElseThrow(() -> notFound(paymentId));
        return PaymentView.of(transactions.get(paymentId), payment);
    }

    /**
     * One page of payments, newest first.
     *
     * @param accountId only those from this account; {@code null} for any
     * @param status    only those in this status; {@code null} for any
     */
    public Page<PaymentView> list(@Nullable UUID accountId, @Nullable TransactionStatus status, int page,
            int size) {
        Page<PaymentTransaction> transactionsPage = transactions.list(accountId, status, page, size);
        Map<UUID, Payment> byId = payments.findAllById(transactionsPage.map(PaymentTransaction::id).getContent())
                .stream().collect(Collectors.toMap(Payment::getTransactionId, Function.identity()));
        return transactionsPage.map(transaction -> PaymentView.of(transaction, byId.get(transaction.id())));
    }

    /** Every call made to the provider for the payment, in order. */
    public List<PaymentAttemptView> attempts(UUID paymentId) {
        if (!payments.existsById(paymentId)) {
            throw notFound(paymentId);
        }
        return attempts.findByTransactionIdOrderByAttemptNumber(paymentId).stream()
                .map(PaymentAttemptView::of)
                .toList();
    }

    private static ResourceNotFoundException notFound(UUID paymentId) {
        return new ResourceNotFoundException(PaymentsErrorCode.PAYMENT_NOT_FOUND,
                "Payment '%s' was not found.".formatted(paymentId));
    }
}
