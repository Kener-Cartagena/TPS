package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.reconciliation.domain.ItemOutcome;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationErrorCode;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItem;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItemRepository;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationRun;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationRunRepository;
import io.github.kenercartagena.tps.reconciliation.domain.ReviewStatus;
import io.github.kenercartagena.tps.reconciliation.domain.RunStatus;
import io.github.kenercartagena.tps.reconciliation.domain.StatementLineRepository;
import io.github.kenercartagena.tps.shared.error.ResourceNotFoundException;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only use cases: runs, their statements and results, and the open discrepancies. */
@Service
@Transactional(readOnly = true)
public class ReconciliationQueries {

    private final ReconciliationRunRepository runs;
    private final ReconciliationItemRepository items;
    private final StatementLineRepository lines;

    ReconciliationQueries(ReconciliationRunRepository runs, ReconciliationItemRepository items,
            StatementLineRepository lines) {
        this.runs = runs;
        this.items = items;
        this.lines = lines;
    }

    /** Runs, newest first; {@code null} filters mean any. */
    public Page<RunView> runs(@Nullable LocalDate date, @Nullable RunStatus status, int page, int size) {
        Specification<ReconciliationRun> filter = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (date != null) {
                predicates.add(cb.equal(root.get("businessDate"), date));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return runs.findAll(filter, PageRequest.of(page, size, Sort.by(Direction.DESC, "startedAt", "id")))
                .map(this::view);
    }

    public RunView run(UUID runId) {
        return view(find(runId));
    }

    /** The results of a run, in the order they were found; {@code null} filters mean any. */
    public Page<ItemView> items(UUID runId, @Nullable ItemOutcome outcome, @Nullable ReviewStatus review, int page,
            int size) {
        ReconciliationRun run = find(runId);
        Specification<ReconciliationItem> filter = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("runId"), runId));
            if (outcome != null) {
                predicates.add(cb.equal(root.get("outcome"), outcome));
            }
            if (review != null) {
                predicates.add(cb.equal(root.get("reviewStatus"), review));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return items.findAll(filter, PageRequest.of(page, size, Sort.by("createdAt", "reference")))
                .map(item -> ItemView.of(item, run.getBusinessDate()));
    }

    public ItemView item(UUID itemId) {
        ReconciliationItem item = items.findById(itemId)
                .orElseThrow(() -> ReconciliationService.itemNotFound(itemId));
        return ItemView.of(item, find(item.getRunId()).getBusinessDate());
    }

    /** The statement a run read, line by line. */
    public Page<StatementLineView> statement(UUID runId, int page, int size) {
        find(runId);
        return lines.findByRunIdOrderByLineNumber(runId, PageRequest.of(page, size)).map(StatementLineView::of);
    }

    /**
     * The discrepancies of the latest run of every day (the unmatched report), the most
     * recent day first: {@code OPEN} ones wait for a person, {@code RESOLVED} ones were
     * handled.
     */
    public Page<ItemView> discrepancies(ReviewStatus review, int page, int size) {
        if (review == ReviewStatus.NOT_REQUIRED) {
            throw new IllegalArgumentException("Discrepancies are OPEN or RESOLVED");
        }
        Page<ReconciliationItem> found = items.findInCurrentRuns(review, PageRequest.of(page, size));
        Set<UUID> runIds = found.stream().map(ReconciliationItem::getRunId).collect(Collectors.toSet());
        Map<UUID, ReconciliationRun> byId = runs.findAllById(runIds).stream()
                .collect(Collectors.toMap(ReconciliationRun::getId, Function.identity()));
        return found.map(item -> ItemView.of(item, byId.get(item.getRunId()).getBusinessDate()));
    }

    private RunView view(ReconciliationRun run) {
        return RunView.of(run, items.countByRunIdAndReviewStatus(run.getId(), ReviewStatus.OPEN));
    }

    private ReconciliationRun find(UUID runId) {
        return runs.findById(runId).orElseThrow(() -> new ResourceNotFoundException(
                ReconciliationErrorCode.RECONCILIATION_RUN_NOT_FOUND,
                "Reconciliation run '%s' was not found.".formatted(runId)));
    }
}
