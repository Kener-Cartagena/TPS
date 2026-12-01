package io.github.kenercartagena.tps.transactions.web;

import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of a reversal. The amount and the accounts are those of the original transaction:
 * only the reason is asked.
 *
 * @param reason why the transaction is reversed; stored as the reversal's description and
 *               shown on the statements of its accounts
 */
record ReversalRequest(
        @NotBlank
        @Size(max = Transaction.MAX_DESCRIPTION_LENGTH)
        @Schema(example = "Deposit registered twice by mistake")
        String reason) {
}
