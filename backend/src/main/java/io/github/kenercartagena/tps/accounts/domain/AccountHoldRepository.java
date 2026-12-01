package io.github.kenercartagena.tps.accounts.domain;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountHoldRepository extends JpaRepository<AccountHold, UUID> {

    /** The hold of an operation, if it placed one. */
    Optional<AccountHold> findByTransactionId(UUID transactionId);

    /** The sum of the holds of the account in the status; zero if there are none. */
    @Query("""
            select coalesce(sum(h.amount), 0) from AccountHold h
            where h.accountId = :accountId and h.status = :status""")
    BigDecimal sumByAccountIdAndStatus(@Param("accountId") UUID accountId,
            @Param("status") HoldStatus status);
}
