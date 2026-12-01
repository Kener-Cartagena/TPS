package io.github.kenercartagena.tps.payments.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {

    /** Every call to the provider for the payment, in order. */
    List<PaymentAttempt> findByTransactionIdOrderByAttemptNumber(UUID transactionId);
}
