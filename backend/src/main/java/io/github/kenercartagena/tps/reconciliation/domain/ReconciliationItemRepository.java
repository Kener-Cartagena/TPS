package io.github.kenercartagena.tps.reconciliation.domain;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Searches with optional filters use {@link JpaSpecificationExecutor} (see {@code ReconciliationQueries}). */
public interface ReconciliationItemRepository
        extends JpaRepository<ReconciliationItem, UUID>, JpaSpecificationExecutor<ReconciliationItem> {

    /** The item, locked {@code FOR UPDATE}: two people cannot resolve it at once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from ReconciliationItem i where i.id = :id")
    Optional<ReconciliationItem> lockById(@Param("id") UUID id);

    List<ReconciliationItem> findByRunId(UUID runId);

    /**
     * The items with this review status in the runs the reports use (completed and not
     * superseded), the most recent day first.
     */
    @Query(value = """
            select i from ReconciliationItem i, ReconciliationRun r
            where r.id = i.runId and r.supersededBy is null
              and r.status = io.github.kenercartagena.tps.reconciliation.domain.RunStatus.COMPLETED
              and i.reviewStatus = :review
            order by r.businessDate desc, i.createdAt, i.reference""",
            countQuery = """
            select count(i) from ReconciliationItem i, ReconciliationRun r
            where r.id = i.runId and r.supersededBy is null
              and r.status = io.github.kenercartagena.tps.reconciliation.domain.RunStatus.COMPLETED
              and i.reviewStatus = :review""")
    Page<ReconciliationItem> findInCurrentRuns(@Param("review") ReviewStatus review, Pageable pageable);

    long countByRunIdAndReviewStatus(UUID runId, ReviewStatus reviewStatus);
}
