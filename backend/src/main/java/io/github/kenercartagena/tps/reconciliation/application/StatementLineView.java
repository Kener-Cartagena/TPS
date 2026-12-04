package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.reconciliation.domain.StatementLine;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One line of the provider's statement, as a run read it.
 *
 * @param amount decimal string, e.g. {@code "1250.50"}
 */
public record StatementLineView(
        int lineNumber,
        String providerPaymentId,
        String reference,
        String amount,
        String currency,
        String status,
        @Nullable String reasonCode,
        Instant receivedAt) {

    static StatementLineView of(StatementLine line) {
        return new StatementLineView(line.getLineNumber(), line.getProviderPaymentId(), line.getReference(),
                line.getAmount().toPlainString(), line.getCurrency(), line.getStatus(), line.getReasonCode(),
                line.getReceivedAt());
    }
}
