package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.payments.PaymentReconciliation;
import io.github.kenercartagena.tps.payments.ReconcilablePayment;
import io.github.kenercartagena.tps.reconciliation.application.ProviderStatement.Line;
import io.github.kenercartagena.tps.reconciliation.application.ReconciliationMatcher.Match;
import io.github.kenercartagena.tps.reconciliation.domain.ItemOutcome;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationErrorCode;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItem;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItemRepository;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationRun;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationRunRepository;
import io.github.kenercartagena.tps.reconciliation.domain.ReviewStatus;
import io.github.kenercartagena.tps.shared.audit.AuditEvent;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.shared.error.ConflictException;
import io.github.kenercartagena.tps.shared.error.ExternalServiceException;
import io.github.kenercartagena.tps.shared.error.ResourceNotFoundException;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reconciles the payments of a day with the provider's statement of that day (ADR 0010),
 * and lets a person resolve what does not match.
 *
 * <p>A run, in steps, none of which holds a database transaction while talking to the
 * provider:
 *
 * <ol>
 *   <li>Start: one run at a time per provider and day.</li>
 *   <li>Read the provider's statement. If it cannot be read, the run fails (502) and
 *       nothing else happens.</li>
 *   <li>Compare it with the payments TPS sent that day ({@link ReconciliationMatcher}).</li>
 *   <li>Settle every payment TPS still has {@code PENDING} and the statement shows final,
 *       each in its own database transaction, exactly as an answer of the provider.</li>
 *   <li>Record the statement, one result per reference, and the counts.</li>
 * </ol>
 *
 * <p>Running a day again is safe: payments already settled now match, and the new run
 * replaces the earlier one in the reports.
 */
@Service
public class ReconciliationService {

    /** Logging context of a run: every log line written during it carries its id. */
    static final String MDC_RUN_ID = "reconciliationRunId";

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final ReconciliationRuns runs;
    private final ReconciliationRunRepository runRepository;
    private final ReconciliationItemRepository items;
    private final ProviderStatements statements;
    private final PaymentReconciliation payments;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ReconciliationService(ReconciliationRuns runs, ReconciliationRunRepository runRepository,
            ReconciliationItemRepository items, ProviderStatements statements, PaymentReconciliation payments,
            ApplicationEventPublisher events, Clock clock) {
        this.runs = runs;
        this.runRepository = runRepository;
        this.items = items;
        this.statements = statements;
        this.payments = payments;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Reconciles the payments of a day (UTC). Today can be reconciled too: its statement
     * is then incomplete, which is enough to settle pending payments, but not to prove
     * that one is missing.
     *
     * @param actorId the user who asked for it; {@code null} for the scheduled daily run
     * @throws BusinessRuleViolationException {@code RECONCILIATION_DATE_INVALID} for a day to come
     * @throws ConflictException {@code RECONCILIATION_IN_PROGRESS}
     * @throws ExternalServiceException {@code PROVIDER_STATEMENT_UNAVAILABLE}, with the
     *         {@code runId} of the failed run
     */
    public RunView run(LocalDate date, @Nullable UUID actorId) {
        if (date.isAfter(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC))) {
            throw new BusinessRuleViolationException(ReconciliationErrorCode.RECONCILIATION_DATE_INVALID,
                    "%s has not started yet: only past days and today can be reconciled.".formatted(date));
        }
        UUID runId = runs.start(payments.provider(), date, actorId);
        MDC.put(MDC_RUN_ID, runId.toString());
        try {
            ProviderStatement statement = read(runId, date, actorId);
            List<ReconcilablePayment> sent = payments.sentBetween(date.atStartOfDay(ZoneOffset.UTC).toInstant(),
                    date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
            List<Match> matches = ReconciliationMatcher.match(statement.lines(), known(sent, statement), sent);
            List<Match> results = matches.stream().map(match -> settle(match, actorId)).toList();
            return runs.complete(runId, statement, sent.size(), results, actorId);
        } catch (ExternalServiceException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Reconciliation run {} of {} stopped by an unexpected error", runId, date, ex);
            runs.fail(runId, "Unexpected error: " + ex.getClass().getSimpleName(), actorId);
            throw ex;
        } finally {
            MDC.remove(MDC_RUN_ID);
        }
    }

    /**
     * A person resolves a discrepancy of the latest run of its day.
     *
     * @throws ResourceNotFoundException {@code RECONCILIATION_ITEM_NOT_FOUND}
     * @throws ConflictException {@code RECONCILIATION_ITEM_NOT_OPEN}, {@code RECONCILIATION_RUN_SUPERSEDED}
     * @throws BusinessRuleViolationException {@code RESOLUTION_NOT_ALLOWED}, or
     *         {@code PAYMENT_NOT_RELEASABLE} from the payments module
     */
    @Transactional
    public ItemView resolve(UUID itemId, ResolutionAction action, String note, UUID actorId) {
        ReconciliationItem item = items.lockById(itemId).orElseThrow(() -> itemNotFound(itemId));
        ReconciliationRun run = runRepository.findById(item.getRunId()).orElseThrow();
        if (run.getSupersededBy() != null) {
            throw new ConflictException(ReconciliationErrorCode.RECONCILIATION_RUN_SUPERSEDED,
                    "A newer reconciliation of %s replaced this one: resolve the item in run %s."
                            .formatted(run.getBusinessDate(), run.getSupersededBy()));
        }
        if (item.getReviewStatus() != ReviewStatus.OPEN) {
            throw new ConflictException(ReconciliationErrorCode.RECONCILIATION_ITEM_NOT_OPEN,
                    "This item is %s: only an open discrepancy can be resolved.".formatted(item.getReviewStatus()));
        }
        if (action == ResolutionAction.RELEASE_PAYMENT) {
            release(item, run, note, actorId);
        }
        item.resolve(action.resolution(), note, actorId, clock.instant());
        events.publishEvent(AuditEvent.of(ReconciliationAuditAction.RECONCILIATION_ITEM_RESOLVED, item.getId(),
                actorId, Map.of("resolution", action.resolution().name(), "outcome", item.getOutcome().name(),
                        "reference", item.getReference(), "runId", run.getId().toString())));
        log.info("Reconciliation item {} ({} {}) resolved by {}: {}", itemId, item.getOutcome(),
                item.getReference(), actorId, action.resolution());
        return ItemView.of(item, run.getBusinessDate());
    }

    private void release(ReconciliationItem item, ReconciliationRun run, String note, UUID actorId) {
        if (item.getOutcome() != ItemOutcome.MISSING_AT_PROVIDER || item.getPaymentId() == null) {
            throw notAllowed("Only the money of a payment missing at the provider can be released; this item is %s."
                    .formatted(item.getOutcome()));
        }
        if (!run.isStatementComplete()) {
            throw notAllowed(("The statement of %s was not complete when this run read it, so it does not prove "
                    + "the provider never had the payment: reconcile the day again once it is over.")
                    .formatted(run.getBusinessDate()));
        }
        payments.releaseUnprocessed(item.getPaymentId(), note, actorId);
    }

    /** Reads the statement; if it cannot be read, the run fails. */
    private ProviderStatement read(UUID runId, LocalDate date, @Nullable UUID actorId) {
        try {
            return statements.fetch(date);
        } catch (ExternalServiceException ex) {
            runs.fail(runId, ex.getMessage(), actorId);
            throw ex.withProperty("runId", runId);
        }
    }

    /** Every TPS payment the run compares: those sent that day, and those the statement lists. */
    private Map<UUID, ReconcilablePayment> known(List<ReconcilablePayment> sent, ProviderStatement statement) {
        Map<UUID, ReconcilablePayment> known = new HashMap<>();
        sent.forEach(payment -> known.put(payment.id(), payment));
        Set<UUID> listed = new HashSet<>();
        for (Line line : statement.lines()) {
            try {
                UUID id = UUID.fromString(line.reference());
                if (!known.containsKey(id)) {
                    listed.add(id);
                }
            } catch (IllegalArgumentException notAUuid) {
                // Not a TPS reference: it will be MISSING_IN_TPS.
            }
        }
        if (!listed.isEmpty()) {
            payments.findAll(listed).forEach(payment -> known.put(payment.id(), payment));
        }
        return known;
    }

    /**
     * Applies the statement to a payment TPS has pending. If it cannot be applied, or the
     * payment ends otherwise than the statement says, the reference is compared again with
     * the payment as it is now.
     */
    private Match settle(Match match, @Nullable UUID actorId) {
        if (match.settle() == null) {
            return match;
        }
        UUID paymentId = match.result().paymentId();
        Line line = match.lines().getFirst();
        try {
            ReconcilablePayment after = payments.applyStatement(paymentId, match.settle(), line.providerPaymentId(),
                    line.reasonCode(), actorId);
            if (after.status() == ReconciliationMatcher.expectedStatus(match.settle())) {
                return ReconciliationMatcher.settled(match, after);
            }
            if (after.status() != TransactionStatus.PENDING) {
                return ReconciliationMatcher.evaluate(match.result().reference(), after, match.lines());
            }
        } catch (RuntimeException ex) {
            log.warn("Payment {} could not be settled from the statement", paymentId, ex);
        }
        return ReconciliationMatcher.unsettled(match);
    }

    private static BusinessRuleViolationException notAllowed(String message) {
        return new BusinessRuleViolationException(ReconciliationErrorCode.RESOLUTION_NOT_ALLOWED, message);
    }

    static ResourceNotFoundException itemNotFound(UUID itemId) {
        return new ResourceNotFoundException(ReconciliationErrorCode.RECONCILIATION_ITEM_NOT_FOUND,
                "Reconciliation item '%s' was not found.".formatted(itemId));
    }
}
