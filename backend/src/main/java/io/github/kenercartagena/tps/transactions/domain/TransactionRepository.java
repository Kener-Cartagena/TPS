package io.github.kenercartagena.tps.transactions.domain;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository
        extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {

    /** The transaction a user created with this idempotency key, if any. */
    Optional<Transaction> findByCreatedByAndIdempotencyKey(UUID createdBy, String idempotencyKey);

    /**
     * The transaction, locked with {@code SELECT ... FOR UPDATE} until the database
     * transaction ends: two reversals of the same transaction are applied one after the
     * other, and the second one sees it already {@code REVERSED}. Use it as the first read
     * of the transaction in a database transaction, so its state is the latest committed.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id")
    Optional<Transaction> lockById(@Param("id") UUID id);

    /** Every reversal of a transaction (completed or rejected), oldest first. */
    List<Transaction> findByReversedTransactionIdOrderByCreatedAtAscIdAsc(UUID reversedTransactionId);
}
