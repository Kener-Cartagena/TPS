package io.github.kenercartagena.tps.payments.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    /**
     * The payment, locked with {@code SELECT ... FOR UPDATE} until the database transaction
     * ends. Lock it after its transaction (the global lock order), as the first read of the
     * payment in the database transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.transactionId = :id")
    Optional<Payment> lockById(@Param("id") UUID id);

    /**
     * The payments of a provider created in {@code [from, to)} that were sent to it (at
     * least one call), or are about to be (the first call is scheduled): those rejected
     * before reaching it have neither.
     */
    @Query("""
            select p from Payment p
            where p.provider = :provider and p.createdAt >= :from and p.createdAt < :to
              and (p.attempts > 0 or p.nextAttemptAt is not null)
            order by p.createdAt, p.transactionId""")
    List<Payment> findSentBetween(@Param("provider") String provider, @Param("from") Instant from,
            @Param("to") Instant to);

    /**
     * Ids of payments due for an attempt, oldest due first, locked {@code FOR UPDATE SKIP
     * LOCKED}: payments another worker has already locked are skipped instead of waited
     * for, so several workers (or instances) never take the same payment.
     */
    @Query(value = """
            select transaction_id from payments
            where next_attempt_at <= :now
            order by next_attempt_at
            limit :limit
            for update skip locked""", nativeQuery = true)
    List<UUID> lockDue(@Param("now") Instant now, @Param("limit") int limit);

    /**
     * Postpones the next attempt of the payments until the lease ends: whoever claimed them
     * calls the provider meanwhile, and nobody else takes them. If it never records an
     * answer (e.g. the application stopped), they are due again when the lease ends.
     */
    @Modifying
    @Query("""
            update Payment p set p.nextAttemptAt = :leaseUntil, p.updatedAt = :now,
            p.version = p.version + 1 where p.transactionId in :ids""")
    int lease(@Param("ids") Collection<UUID> ids, @Param("leaseUntil") Instant leaseUntil,
            @Param("now") Instant now);
}
