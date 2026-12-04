package io.github.kenercartagena.tps.transactions.web;

import io.github.kenercartagena.tps.identity.CurrentUser;
import io.github.kenercartagena.tps.identity.Permissions;
import io.github.kenercartagena.tps.shared.web.ApiPaths;
import io.github.kenercartagena.tps.transactions.IdempotencyKey;
import io.github.kenercartagena.tps.transactions.application.TransactionEngine;
import io.github.kenercartagena.tps.transactions.application.TransactionView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reversals: the correction of a completed transaction. Reading them is in
 * {@link TransactionController} ({@code GET .../reversals}), with the other reads.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/transactions/{transactionId}/reversals")
@Tag(name = "Transactions")
class ReversalController {

    private final TransactionEngine engine;

    ReversalController(TransactionEngine engine) {
        this.engine = engine;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.REVERSAL_EXECUTE + "')")
    @Operation(summary = "Reverse a transaction",
            description = "Moves the amount of a COMPLETED deposit, withdrawal or transfer back, "
                    + "with a new REVERSAL transaction and journal entry, and marks the original "
                    + "REVERSED; the original entry is kept. The accounts must be ACTIVE, and the "
                    + "one debited now must have the funds. 404 if the transaction does not exist. "
                    + OperationDocs.OUTCOMES + " Rule codes: TRANSACTION_ALREADY_REVERSED, "
                    + "TRANSACTION_NOT_REVERSIBLE, INSUFFICIENT_FUNDS, " + OperationDocs.ACCOUNT_RULES
                    + ". Requires REVERSAL_EXECUTE.")
    @ApiResponse(responseCode = "201", description = "The reversal transaction, COMPLETED; Location points to it.",
            useReturnTypeSchema = true)
    public ResponseEntity<TransactionView> reverse(@AuthenticationPrincipal Jwt token,
            @PathVariable UUID transactionId,
            @RequestHeader(IdempotencyKey.HEADER) @Parameter(description = OperationDocs.KEY_DESCRIPTION)
            @Pattern(regexp = IdempotencyKey.FORMAT, message = OperationDocs.INVALID_KEY)
            String idempotencyKey,
            @Valid @RequestBody ReversalRequest request, HttpServletResponse response) {
        return TransactionResponses.of(engine.reverse(transactionId, request.reason(),
                new IdempotencyKey(idempotencyKey), CurrentUser.id(token)), response);
    }
}
