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
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Transfers between customer accounts. */
@RestController
@RequestMapping(ApiPaths.API_V1)
@Tag(name = "Transactions")
class TransferController {

    private final TransactionEngine engine;

    TransferController(TransactionEngine engine) {
        this.engine = engine;
    }

    @PostMapping("/transfers")
    @PreAuthorize("hasAuthority('" + Permissions.TRANSFER_EXECUTE + "')")
    @Operation(summary = "Transfer money between two accounts",
            description = "Both accounts must be ACTIVE and in the given currency, and the "
                    + "source must have the funds; the debit and the credit happen together or "
                    + "not at all. The accounts must be different (400). " + OperationDocs.OUTCOMES
                    + " Rule codes: INSUFFICIENT_FUNDS, " + OperationDocs.ACCOUNT_RULES
                    + ". Requires TRANSFER_EXECUTE.")
    @ApiResponse(responseCode = "201", description = "The transaction, COMPLETED; Location points to it.",
            useReturnTypeSchema = true)
    public ResponseEntity<TransactionView> transfer(@AuthenticationPrincipal Jwt token,
            @RequestHeader(IdempotencyKey.HEADER) @Parameter(description = OperationDocs.KEY_DESCRIPTION)
            @Pattern(regexp = IdempotencyKey.FORMAT, message = OperationDocs.INVALID_KEY)
            String idempotencyKey,
            @Valid @RequestBody TransferRequest request, HttpServletResponse response) {
        return TransactionResponses.of(engine.submit(request.toTransfer(),
                new IdempotencyKey(idempotencyKey), CurrentUser.id(token)), response);
    }
}
