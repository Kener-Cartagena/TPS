package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationRun;
import io.github.kenercartagena.tps.reconciliation.domain.RunStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Read model of a reconciliation run.
 *
 * @param businessDate      the day reconciled (UTC)
 * @param statementComplete whether the statement covered the whole day; {@code null} if it
 *                          was never read
 * @param statementLines    lines in the statement
 * @param tpsPayments       payments TPS sent that day
 * @param matched           references on which both sides agree
 * @param settled           pending payments the statement settled
 * @param discrepancies     results that are discrepancies: open, or keeping the resolution
 *                          a person gave the same discrepancy in an earlier run of the day
 * @param openDiscrepancies of those, how many are still waiting for a person
 * @param supersededBy      the newer run of the same day that replaces this one in the
 *                          reports, if any
 * @param startedBy         who asked for it; {@code null} for the scheduled daily run
 */
public record RunView(
        UUID id,
        String provider,
        LocalDate businessDate,
        RunStatus status,
        @Nullable Boolean statementComplete,
        int statementLines,
        int tpsPayments,
        int matched,
        int settled,
        int discrepancies,
        long openDiscrepancies,
        @Nullable String failureReason,
        @Nullable UUID supersededBy,
        @Nullable UUID startedBy,
        Instant startedAt,
        @Nullable Instant finishedAt) {

    static RunView of(ReconciliationRun run, long openDiscrepancies) {
        return new RunView(run.getId(), run.getProvider(), run.getBusinessDate(), run.getStatus(),
                run.getStatementComplete(), run.getStatementLines(), run.getTpsPayments(), run.getMatched(),
                run.getSettled(), run.getDiscrepancies(), openDiscrepancies, run.getFailureReason(),
                run.getSupersededBy(), run.getStartedBy(), run.getStartedAt(), run.getFinishedAt());
    }
}
