package io.github.kenercartagena.tps.reconciliation.web;

import io.github.kenercartagena.tps.reconciliation.application.ResolutionAction;
import io.github.kenercartagena.tps.reconciliation.domain.ReconciliationItem;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body to resolve a discrepancy.
 *
 * @param note why, for whoever reads it later (e.g. the provider's ticket number)
 */
record ResolutionRequest(
        @NotNull ResolutionAction action,
        @NotBlank @Size(max = ReconciliationItem.MAX_NOTE_LENGTH)
        @Schema(example = "Claim 4411 opened with the provider; they confirmed the extra 1.00 is their fee.")
        String note) {
}
