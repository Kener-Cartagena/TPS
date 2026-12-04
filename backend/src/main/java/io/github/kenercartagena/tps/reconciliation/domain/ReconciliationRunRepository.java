package io.github.kenercartagena.tps.reconciliation.domain;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Searches with optional filters use {@link JpaSpecificationExecutor} (see {@code ReconciliationQueries}). */
public interface ReconciliationRunRepository
        extends JpaRepository<ReconciliationRun, UUID>, JpaSpecificationExecutor<ReconciliationRun> {

    /** The run, locked {@code FOR UPDATE} until the database transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ReconciliationRun r where r.id = :id")
    Optional<ReconciliationRun> lockById(@Param("id") UUID id);

    /** The run of the day still running, locked {@code FOR UPDATE}, if there is one. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from ReconciliationRun r
            where r.provider = :provider and r.businessDate = :date
              and r.status = io.github.kenercartagena.tps.reconciliation.domain.RunStatus.RUNNING""")
    Optional<ReconciliationRun> lockRunning(@Param("provider") String provider, @Param("date") LocalDate date);

    /**
     * The completed run of the day that the reports use (the latest: not superseded), other
     * than {@code exceptId}, locked {@code FOR UPDATE}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from ReconciliationRun r
            where r.provider = :provider and r.businessDate = :date
              and r.status = io.github.kenercartagena.tps.reconciliation.domain.RunStatus.COMPLETED
              and r.supersededBy is null and r.id <> :exceptId""")
    Optional<ReconciliationRun> lockCurrent(@Param("provider") String provider, @Param("date") LocalDate date,
            @Param("exceptId") UUID exceptId);
}
