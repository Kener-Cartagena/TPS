package io.github.kenercartagena.tps.reconciliation.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/**
 * Request body to reconcile a day.
 *
 * @param date the day whose payments are reconciled (UTC), e.g. {@code 2026-11-30}
 */
record RunRequest(
        @NotNull @Schema(description = "The day to reconcile (UTC); not a day to come", example = "2026-11-30")
        LocalDate date) {
}
