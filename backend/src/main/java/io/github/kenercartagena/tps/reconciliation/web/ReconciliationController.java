package io.github.kenercartagena.tps.reconciliation.web;

import io.github.kenercartagena.tps.identity.CurrentUser;
import io.github.kenercartagena.tps.identity.Permissions;
import io.github.kenercartagena.tps.reconciliation.application.ItemView;
import io.github.kenercartagena.tps.reconciliation.application.ReconciliationQueries;
import io.github.kenercartagena.tps.reconciliation.application.ReconciliationService;
import io.github.kenercartagena.tps.reconciliation.application.RunView;
import io.github.kenercartagena.tps.reconciliation.application.StatementLineView;
import io.github.kenercartagena.tps.reconciliation.domain.ItemOutcome;
import io.github.kenercartagena.tps.reconciliation.domain.ReviewStatus;
import io.github.kenercartagena.tps.reconciliation.domain.RunStatus;
import io.github.kenercartagena.tps.shared.web.ApiPaths;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Reconciliation of payments with the provider's statements: runs, their results, and
 * the discrepancies a person must resolve.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/reconciliation")
@Tag(name = "Reconciliation")
class ReconciliationController {

    private final ReconciliationService reconciliation;
    private final ReconciliationQueries queries;

    ReconciliationController(ReconciliationService reconciliation, ReconciliationQueries queries) {
        this.reconciliation = reconciliation;
        this.queries = queries;
    }

    @PostMapping("/runs")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_RUN + "')")
    @Operation(summary = "Reconcile the payments of a day", description = """
            Reads the provider's statement of the day (UTC) and compares it with the \
            payments TPS sent that day, one reference at a time. A payment TPS still has \
            PENDING that the statement shows APPROVED, DECLINED or FAILED is settled as the \
            statement says (it completes, or its money is released). Every other difference \
            is an OPEN discrepancy: MISSING_AT_PROVIDER, MISSING_IN_TPS, AMOUNT_MISMATCH, \
            STATUS_MISMATCH, DUPLICATE_AT_PROVIDER. Today can be reconciled: its statement \
            is incomplete (statementComplete false). Reconciling a day again is safe, and \
            the new run replaces the earlier one. Responses: 201 with the run; 409 \
            RECONCILIATION_IN_PROGRESS; 422 RECONCILIATION_DATE_INVALID for a day to come; \
            502 PROVIDER_STATEMENT_UNAVAILABLE with the runId of the failed run. Requires \
            RECONCILIATION_RUN.""")
    @ApiResponse(responseCode = "201", description = "The finished run; Location points to it.",
            useReturnTypeSchema = true)
    public ResponseEntity<RunView> startRun(@AuthenticationPrincipal Jwt token,
            @Valid @RequestBody RunRequest request) {
        RunView run = reconciliation.run(request.date(), CurrentUser.id(token));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(run.id())
                .toUri();
        return ResponseEntity.created(location).body(run);
    }

    @GetMapping("/runs")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_READ + "')")
    @Operation(summary = "List reconciliation runs", description = """
            Newest first, including failed and superseded ones. Optional filters: date \
            (the day reconciled, YYYY-MM-DD), status (RUNNING, COMPLETED, FAILED). Requires \
            RECONCILIATION_READ.""")
    public PagedModel<RunView> listRuns(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate date,
            @RequestParam(required = false) @Nullable RunStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(queries.runs(date, status, page, size));
    }

    @GetMapping("/runs/{runId}")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_READ + "')")
    @Operation(summary = "Get a reconciliation run", description = """
            Its counts, how many discrepancies are still open, and whether a newer run of \
            the same day superseded it. Requires RECONCILIATION_READ.""")
    public RunView getRun(@PathVariable UUID runId) {
        return queries.run(runId);
    }

    @GetMapping("/runs/{runId}/items")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_READ + "')")
    @Operation(summary = "List the results of a run", description = """
            One per payment reference: what TPS has, what the statement says, the outcome \
            and whether it needs a person (reviewStatus OPEN). Optional filters: outcome, \
            reviewStatus. Requires RECONCILIATION_READ.""")
    public PagedModel<ItemView> listRunItems(@PathVariable UUID runId,
            @RequestParam(required = false) @Nullable ItemOutcome outcome,
            @RequestParam(required = false) @Nullable ReviewStatus reviewStatus,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(queries.items(runId, outcome, reviewStatus, page, size));
    }

    @GetMapping("/runs/{runId}/statement")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_READ + "')")
    @Operation(summary = "Get the statement a run read", description = """
            The provider's statement line by line, exactly as the run read it. Requires \
            RECONCILIATION_READ.""")
    public PagedModel<StatementLineView> getRunStatement(@PathVariable UUID runId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(500) int size) {
        return new PagedModel<>(queries.statement(runId, page, size));
    }

    @GetMapping("/discrepancies")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_READ + "')")
    @Operation(summary = "List discrepancies (the unmatched report)", description = """
            The discrepancies of the latest run of every day, the most recent day first: \
            reviewStatus OPEN (default) for those waiting for a person, RESOLVED for those \
            already handled. Requires RECONCILIATION_READ.""")
    public PagedModel<ItemView> listDiscrepancies(
            @RequestParam(defaultValue = "OPEN") DiscrepancyStatus reviewStatus,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(queries.discrepancies(reviewStatus.reviewStatus(), page, size));
    }

    @GetMapping("/items/{itemId}")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_READ + "')")
    @Operation(summary = "Get the result of a payment reference", description = "Requires RECONCILIATION_READ.")
    public ItemView getItem(@PathVariable UUID itemId) {
        return queries.item(itemId);
    }

    @PostMapping("/items/{itemId}/resolution")
    @PreAuthorize("hasAuthority('" + Permissions.RECONCILIATION_RUN + "')")
    @Operation(summary = "Resolve a discrepancy", description = """
            action ACKNOWLEDGE: it was looked into and is handled outside TPS; no money \
            moves. action RELEASE_PAYMENT: only for MISSING_AT_PROVIDER of a payment still \
            PENDING whose retries ran out, found by a run whose statement was complete: the \
            provider never had it, so the payment FAILS (PAYMENT_NOT_PROCESSED) and its \
            money is released. A note is required and kept with the item and in the audit \
            trail. Responses: 200 with the item; 409 RECONCILIATION_ITEM_NOT_OPEN or \
            RECONCILIATION_RUN_SUPERSEDED; 422 RESOLUTION_NOT_ALLOWED or \
            PAYMENT_NOT_RELEASABLE. Requires RECONCILIATION_RUN.""")
    public ItemView resolveItem(@AuthenticationPrincipal Jwt token, @PathVariable UUID itemId,
            @Valid @RequestBody ResolutionRequest request) {
        return reconciliation.resolve(itemId, request.action(), request.note(), CurrentUser.id(token));
    }

    /** The review statuses a discrepancy can have. */
    enum DiscrepancyStatus {
        OPEN(ReviewStatus.OPEN),
        RESOLVED(ReviewStatus.RESOLVED);

        private final ReviewStatus reviewStatus;

        DiscrepancyStatus(ReviewStatus reviewStatus) {
            this.reviewStatus = reviewStatus;
        }

        ReviewStatus reviewStatus() {
            return reviewStatus;
        }
    }
}
