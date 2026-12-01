package io.github.kenercartagena.tps.simulator.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SimulatedPaymentRepository extends JpaRepository<SimulatedPayment, String> {

    /** The payment, locked {@code FOR UPDATE}: two calls with the same reference are answered one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from SimulatedPayment p where p.reference = :reference")
    Optional<SimulatedPayment> lockByReference(@Param("reference") String reference);
}
