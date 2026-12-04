package io.github.kenercartagena.tps.transactions.web;

import io.github.kenercartagena.tps.identity.CurrentUser;
import io.github.kenercartagena.tps.identity.Permissions;
import io.github.kenercartagena.tps.shared.web.ApiPaths;
import io.github.kenercartagena.tps.transactions.IdempotencyKey;
import io.github.kenercartagena.tps.transactions.application.TransactionEngine;
import io.github.kenercartagena.tps.transactions.application.TransactionRequest;
import io.github.kenercartagena.tps.transactions.application.TransactionView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Cash operations at a branch: deposits and withdrawals. */
@RestController
@RequestMapping(ApiPaths.API_V1)
@Tag(name = "Transactions")
class CashOperationController {

    private final TransactionEngine engine;

    CashOperationController(TransactionEngine engine) {
        this.engine = engine;
    }

    @PostMapping("/deposits")
    @PreAuthorize("hasAuthority('" + Permissions.DEPOSIT_EXECUTE + "')")
    @Operation(summary = "Deposit cash into an account",
            description = "The account must be ACTIVE and in the given currency. "
                    + OperationDocs.OUTCOMES + " Rule codes: " + OperationDocs.ACCOUNT_RULES
                    + ". Requires DEPOSIT_EXECUTE.")
    @ApiResponse(responseCode = "201", description = "The transaction, COMPLETED; Location points to it.",
            useReturnTypeSchema = true)
    public ResponseEntity<TransactionView> deposit(@AuthenticationPrincipal Jwt token,
            @RequestHeader(IdempotencyKey.HEADER) @Parameter(description = OperationDocs.KEY_DESCRIPTION)
            @Pattern(regexp = IdempotencyKey.FORMAT, message = OperationDocs.INVALID_KEY)
            String idempotencyKey,
            @Valid @RequestBody CashOperationRequest request, HttpServletResponse response) {
        return submit(request.toDeposit(), idempotencyKey, token, response);
    }

    @PostMapping("/withdrawals")
    @PreAuthorize("hasAuthority('" + Permissions.WITHDRAWAL_EXECUTE + "')")
    @Operation(summary = "Withdraw cash from an account",
            description = "The account must be ACTIVE, in the given currency, and have the "
                    + "funds. " + OperationDocs.OUTCOMES + " Rule codes: INSUFFICIENT_FUNDS, "
                    + OperationDocs.ACCOUNT_RULES + ". Requires WITHDRAWAL_EXECUTE.")
    @ApiResponse(responseCode = "201", description = "The transaction, COMPLETED; Location points to it.",
            useReturnTypeSchema = true)
    public ResponseEntity<TransactionView> withdraw(@AuthenticationPrincipal Jwt token,
            @RequestHeader(IdempotencyKey.HEADER) @Parameter(description = OperationDocs.KEY_DESCRIPTION)
            @Pattern(regexp = IdempotencyKey.FORMAT, message = OperationDocs.INVALID_KEY)
            String idempotencyKey,
            @Valid @RequestBody CashOperationRequest request, HttpServletResponse response) {
        return submit(request.toWithdrawal(), idempotencyKey, token, response);
    }

    private ResponseEntity<TransactionView> submit(TransactionRequest request, String idempotencyKey,
            Jwt token, HttpServletResponse response) {
        return TransactionResponses.of(
                engine.submit(request, new IdempotencyKey(idempotencyKey), CurrentUser.id(token)),
                response);
    }
}
