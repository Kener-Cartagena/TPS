package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.reconciliation.application.ProviderStatement.Line;
import io.github.kenercartagena.tps.reconciliation.application.ReconciliationMatcher.Match;
import io.github.kenercartagena.tps.reconciliation.domain.ItemOutcome;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationErrorCode;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItem;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItemRepository;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationRun;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationRunRepository;
import io.github.kenercartagena.tps.reconciliation.domain.ReviewStatus;
import io.github.kenercartagena.tps.reconciliation.domain.StatementLine;
import io.github.kenercartagena.tps.reconciliation.domain.StatementLineRepository;
import io.github.kenercartagena.tps.shared.audit.AuditEvent;
import io.github.kenercartagena.tps.shared.error.ConflictException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The short database transactions of a reconciliation run: starting it, and recording
 * how it ended. Everything in between (reading the statement, comparing, settling
 * payments) happens outside them, so a slow provider never holds a lock or a connection.
 */
@Component
class ReconciliationRuns {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationRuns.class);

    private final ReconciliationRunRepository runs;
    private final StatementLineRepository lines;
    private final ReconciliationItemRepository items;
    private final ReconciliationProperties properties;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ReconciliationRuns(ReconciliationRunRepository runs, StatementLineRepository lines,
            ReconciliationItemRepository items, ReconciliationProperties properties,
            ApplicationEventPublisher events, Clock clock) {
        this.runs = runs;
        this.lines = lines;
        this.items = items;
        this.properties = properties;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Starts a run of the day: one at a time per provider and day. A run still
     * {@code RUNNING} after {@code tps.reconciliation.run-timeout} was abandoned (its
     * process stopped): it is failed, and the new one starts.
     *
     * @return the new run's id
     * @throws ConflictException {@code RECONCILIATION_IN_PROGRESS}
     */
    @Transactional
    UUID start(String provider, LocalDate date, @Nullable UUID actorId) {
        Instant now = clock.instant();
        Optional<ReconciliationRun> running = runs.lockRunning(provider, date);
        if (running.isPresent()) {
            ReconciliationRun abandoned = running.get();
            if (!abandoned.isAbandoned(properties.runTimeout(), now)) {
                throw inProgress(date, null);
            }
            abandoned.fail("Abandoned: still running after " + properties.runTimeout(), now);
            runs.flush();
            audit(ReconciliationAuditAction.RECONCILIATION_RUN_FAILED, abandoned, null,
                    Map.of("reason", "ABANDONED"));
            log.warn("Reconciliation run {} of {} was abandoned; failed", abandoned.getId(), date);
        }
        try {
            return runs.saveAndFlush(ReconciliationRun.start(provider, date, actorId, now)).getId();
        } catch (DataIntegrityViolationException ex) {
            // Another run of the day started at the very same moment.
            throw inProgress(date, ex);
        }
    }

    /** The run could not finish: nothing it compared is kept. */
    @Transactional
    void fail(UUID runId, String reason, @Nullable UUID actorId) {
        ReconciliationRun run = runs.lockById(runId).orElseThrow();
        run.fail(reason, clock.instant());
        audit(ReconciliationAuditAction.RECONCILIATION_RUN_FAILED, run, actorId,
                Map.of("businessDate", run.getBusinessDate().toString(), "reason", run.getFailureReason()));
        log.atError().setMessage("Reconciliation run {} of {} failed: {}")
                .addArgument(runId).addArgument(run.getBusinessDate()).addArgument(reason)
                .addKeyValue("event", "reconciliation.run_failed")
                .log();
    }

    /**
     * Records how the run ended: the statement as it was read, one result per reference,
     * and the counts. The run replaces the earlier completed run of the same day in the
     * reports; a discrepancy a person already acknowledged there keeps its resolution.
     */
    @Transactional
    RunView complete(UUID runId, ProviderStatement statement, int tpsPayments, List<Match> matches,
            @Nullable UUID actorId) {
        Instant now = clock.instant();
        ReconciliationRun run = runs.lockById(runId).orElseThrow();

        List<StatementLine> read = new ArrayList<>();
        int number = 0;
        for (Line line : statement.lines()) {
            read.add(new StatementLine(runId, ++number, line.providerPaymentId(), line.reference(), line.amount(),
                    line.currency(), line.status(), line.reasonCode(), line.receivedAt()));
        }
        lines.saveAll(read);

        Optional<ReconciliationRun> earlier = runs.lockCurrent(run.getProvider(), run.getBusinessDate(), runId);
        Map<String, ReconciliationItem> earlierItems = earlier
                .map(previous -> items.findByRunId(previous.getId()).stream()
                        .collect(Collectors.toMap(ReconciliationItem::getReference, Function.identity())))
                .orElse(Map.of());
        List<ReconciliationItem> results = new ArrayList<>();
        for (Match match : matches) {
            ReconciliationItem item = ReconciliationItem.of(runId, match.result(), now);
            ReconciliationItem before = earlierItems.get(item.getReference());
            if (before != null && item.repeats(before)) {
                item.keepResolutionOf(before);
            }
            results.add(item);
        }
        items.saveAll(results);

        int matched = count(matches, ItemOutcome.MATCHED);
        int settled = count(matches, ItemOutcome.SETTLED_FROM_STATEMENT);
        int discrepancies = (int) matches.stream().filter(match -> match.result().review() == ReviewStatus.OPEN)
                .count();
        run.complete(statement.complete(), statement.lines().size(), tpsPayments, matched, settled, discrepancies,
                now);
        earlier.ifPresent(previous -> previous.supersede(runId));

        long open = results.stream().filter(item -> item.getReviewStatus() == ReviewStatus.OPEN).count();
        audit(ReconciliationAuditAction.RECONCILIATION_RUN_COMPLETED, run, actorId, Map.of(
                "businessDate", run.getBusinessDate().toString(),
                "statementComplete", String.valueOf(statement.complete()),
                "matched", String.valueOf(matched),
                "settled", String.valueOf(settled),
                "discrepancies", String.valueOf(discrepancies)));
        for (ReconciliationItem item : results) {
            if (item.getReviewStatus() == ReviewStatus.OPEN) {
                log.atWarn().setMessage("Reconciliation of {}: {} {}")
                        .addArgument(run.getBusinessDate()).addArgument(item.getOutcome())
                        .addArgument(item.getReference())
                        .addKeyValue("event", "reconciliation.discrepancy_found")
                        .addKeyValue("outcome", item.getOutcome())
                        .addKeyValue("reference", item.getReference())
                        .log();
            }
        }
        log.atInfo().setMessage("Reconciliation run {} of {}: {} statement lines, {} TPS payments, {} matched, "
                        + "{} settled, {} discrepancies ({} open)")
                .addArgument(runId).addArgument(run.getBusinessDate()).addArgument(statement.lines().size())
                .addArgument(tpsPayments).addArgument(matched).addArgument(settled).addArgument(discrepancies)
                .addArgument(open)
                .addKeyValue("event", "reconciliation.run_completed")
                .log();
        return RunView.of(run, open);
    }

    private void audit(ReconciliationAuditAction action, ReconciliationRun run, @Nullable UUID actorId,
            Map<String, String> details) {
        events.publishEvent(AuditEvent.of(action, run.getId(), actorId, details));
    }

    private static int count(List<Match> matches, ItemOutcome outcome) {
        return (int) matches.stream().filter(match -> match.result().outcome() == outcome).count();
    }

    private static ConflictException inProgress(LocalDate date, @Nullable Throwable cause) {
        String message = "The payments of %s are being reconciled right now. Try again when it ends.".formatted(date);
        return cause == null
                ? new ConflictException(ReconciliationErrorCode.RECONCILIATION_IN_PROGRESS, message)
                : new ConflictException(ReconciliationErrorCode.RECONCILIATION_IN_PROGRESS, message, cause);
    }
}
