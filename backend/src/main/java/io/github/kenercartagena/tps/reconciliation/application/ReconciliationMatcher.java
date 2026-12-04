package io.github.kenercartagena.tps.reconciliation.application;

import io.github.kenercartagena.tps.payments.ReconcilablePayment;
import io.github.kenercartagena.tps.payments.StatementOutcome;
import io.github.kenercartagena.tps.reconciliation.application.ProviderStatement.Line;
import io.github.kenercartagena.tps.reconciliation.domain.ItemOutcome;
import io.github.kenercartagena.tps.reconciliation.domain.ItemResult;
import io.github.kenercartagena.tps.reconciliation.domain.ReviewStatus;
import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The matching rules of reconciliation (ADR 0010): compares what TPS sent to the provider
 * with what the provider's statement says, one payment reference at a time. Pure logic,
 * no database and no provider: everything it needs is passed in.
 *
 * <p>The key is the reference: TPS sends each payment's id as its reference, and the
 * provider lists it with each line. For each reference, in this order:
 *
 * <ol>
 *   <li>Listed more than once: {@code DUPLICATE_AT_PROVIDER}.</li>
 *   <li>Not a TPS payment: {@code MISSING_IN_TPS} (paid outside TPS).</li>
 *   <li>Another amount or currency: {@code AMOUNT_MISMATCH}.</li>
 *   <li>The statuses: the provider's {@code APPROVED}, {@code DECLINED} and {@code FAILED}
 *       match TPS's {@code COMPLETED}, {@code REJECTED} and {@code FAILED}
 *       ({@code MATCHED}); if TPS still has it {@code PENDING}, the statement settles it
 *       ({@code SETTLED_FROM_STATEMENT}); pending on both sides is
 *       {@code PENDING_AT_PROVIDER}; anything else is a {@code STATUS_MISMATCH}.</li>
 * </ol>
 *
 * <p>A payment TPS sent that day and the statement does not list is
 * {@code MISSING_AT_PROVIDER}: a discrepancy if TPS completed it (money left TPS) or gave
 * up asking (retries exhausted); nothing to review if nothing moved on either side, or TPS
 * is still asking.
 *
 * <p>Every discrepancy is {@code OPEN}, for a person to review; everything else needs no
 * review.
 */
public final class ReconciliationMatcher {

    private ReconciliationMatcher() {
    }

    /**
     * What one reference is, and what to do about it.
     *
     * @param settle the final status the statement shows for a payment TPS has
     *               {@code PENDING}: the run applies it, and the reference is then
     *               {@code SETTLED_FROM_STATEMENT}; {@code null} if there is nothing to apply
     * @param lines  the statement's lines with the reference (none if it is missing)
     */
    public record Match(ItemResult result, @Nullable StatementOutcome settle, List<Line> lines) {

        public Match {
            Objects.requireNonNull(result, "result");
            lines = List.copyOf(lines);
        }

        /** The same match, with the TPS side of {@code tps} (built without a payment at hand). */
        Match withPayment(ItemResult tps) {
            ItemResult with = new ItemResult(result.reference(), tps.paymentId(), result.outcome(), result.review(),
                    tps.tpsStatus(), tps.tpsAmount(), tps.tpsCurrency(), result.providerPaymentId(),
                    result.providerStatus(), result.providerAmount(), result.providerCurrency(),
                    result.statementLines(), result.detail());
            return new Match(with, null, lines);
        }
    }

    /**
     * Compares a statement with the payments of TPS.
     *
     * @param payments   every TPS payment the statement or {@code sentThatDay} refers to,
     *                   by id
     * @param sentThatDay the payments TPS sent to the provider on the statement's day
     * @return one match per reference: first those of the statement, in its order, then
     *         those it does not list
     */
    public static List<Match> match(List<Line> lines, Map<UUID, ReconcilablePayment> payments,
            Collection<ReconcilablePayment> sentThatDay) {
        Map<String, List<Line>> byReference = new LinkedHashMap<>();
        for (Line line : lines) {
            byReference.computeIfAbsent(line.reference(), reference -> new ArrayList<>()).add(line);
        }
        List<Match> matches = new ArrayList<>();
        byReference.forEach((reference, listed) ->
                matches.add(evaluate(reference, paymentOf(reference, payments), listed)));
        for (ReconcilablePayment payment : sentThatDay) {
            if (!byReference.containsKey(payment.id().toString())) {
                matches.add(missingAtProvider(payment));
            }
        }
        return matches;
    }

    /** The match of a reference the statement lists ({@code lines} is not empty). */
    public static Match evaluate(String reference, @Nullable ReconcilablePayment payment, List<Line> lines) {
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("A listed reference has at least one line");
        }
        Line line = lines.getFirst();
        if (lines.size() > 1) {
            return discrepancy(reference, payment, lines, ItemOutcome.DUPLICATE_AT_PROVIDER,
                    "The statement lists it %d times.".formatted(lines.size()));
        }
        if (payment == null) {
            return discrepancy(reference, null, lines, ItemOutcome.MISSING_IN_TPS,
                    "TPS has no payment with this reference: it was paid outside TPS.");
        }
        if (line.amount().compareTo(payment.amount()) != 0 || !line.currency().equals(payment.currency().name())) {
            return discrepancy(reference, payment, lines, ItemOutcome.AMOUNT_MISMATCH,
                    "TPS sent %s %s; the statement shows %s %s.".formatted(amount(payment.amount()),
                            payment.currency(), amount(line.amount()), line.currency()));
        }
        TransactionStatus status = payment.status();
        if (line.status().equals("PENDING")) {
            return status == TransactionStatus.PENDING
                    ? match(reference, payment, lines, ItemOutcome.PENDING_AT_PROVIDER, ReviewStatus.NOT_REQUIRED,
                            null, "Pending on both sides: the provider has not decided yet.")
                    : discrepancy(reference, payment, lines, ItemOutcome.STATUS_MISMATCH,
                            "TPS has it %s; the provider still has it PENDING.".formatted(status));
        }
        Optional<StatementOutcome> outcome = finalOutcome(line.status());
        if (outcome.isEmpty()) {
            return discrepancy(reference, payment, lines, ItemOutcome.STATUS_MISMATCH,
                    "The statement shows it %s%s; TPS has it %s.".formatted(line.status(), reason(line), status));
        }
        if (status == TransactionStatus.PENDING) {
            return match(reference, payment, lines, ItemOutcome.SETTLED_FROM_STATEMENT, ReviewStatus.NOT_REQUIRED,
                    outcome.get(), "TPS had no final answer; the statement shows it %s%s."
                            .formatted(line.status(), reason(line)));
        }
        if (status == expectedStatus(outcome.get())) {
            return match(reference, payment, lines, ItemOutcome.MATCHED, ReviewStatus.NOT_REQUIRED, null,
                    "%s in TPS, %s at the provider.".formatted(status, line.status()));
        }
        return discrepancy(reference, payment, lines, ItemOutcome.STATUS_MISMATCH,
                "TPS has it %s; the statement shows it %s%s.".formatted(status, line.status(), reason(line)));
    }

    /** The match of a payment the run settled as the statement says. */
    public static Match settled(Match match, ReconcilablePayment after) {
        if (match.settle() == null) {
            throw new IllegalArgumentException("Nothing to settle for " + match.result().reference());
        }
        Line line = match.lines().getFirst();
        return match(match.result().reference(), after, match.lines(), ItemOutcome.SETTLED_FROM_STATEMENT,
                ReviewStatus.NOT_REQUIRED, null, "TPS had no final answer; settled as the statement shows it: %s%s."
                        .formatted(line.status(), reason(line)));
    }

    /** The match of a payment the statement shows final, but that could not be settled. */
    public static Match unsettled(Match match) {
        Line line = match.lines().getFirst();
        ItemResult result = match.result();
        return discrepancy(result.reference(), null, match.lines(), ItemOutcome.STATUS_MISMATCH,
                "TPS still has it PENDING; the statement shows it %s%s, which could not be applied."
                        .formatted(line.status(), reason(line)))
                .withPayment(result);
    }

    /** The match of a payment TPS sent and the statement does not list. */
    public static Match missingAtProvider(ReconcilablePayment payment) {
        String reference = payment.id().toString();
        return switch (payment.status()) {
            case COMPLETED -> discrepancy(reference, payment, List.of(), ItemOutcome.MISSING_AT_PROVIDER,
                    "TPS completed it (the money left TPS), but the statement does not list it.");
            case PENDING -> payment.retriesExhausted()
                    ? discrepancy(reference, payment, List.of(), ItemOutcome.MISSING_AT_PROVIDER,
                            "Pending in TPS, retries exhausted, and not in the statement: if the statement is "
                                    + "complete, the provider never had it and its money can be released.")
                    : match(reference, payment, List.of(), ItemOutcome.MISSING_AT_PROVIDER,
                            ReviewStatus.NOT_REQUIRED, null,
                            "Pending in TPS and still being sent: not in the statement yet.");
            default -> match(reference, payment, List.of(), ItemOutcome.MISSING_AT_PROVIDER,
                    ReviewStatus.NOT_REQUIRED, null,
                    "%s in TPS and not in the statement: nothing was paid on either side."
                            .formatted(payment.status()));
        };
    }

    /** The TPS status that matches a final status of the provider. */
    public static TransactionStatus expectedStatus(StatementOutcome outcome) {
        return switch (outcome) {
            case APPROVED -> TransactionStatus.COMPLETED;
            case DECLINED -> TransactionStatus.REJECTED;
            case FAILED -> TransactionStatus.FAILED;
        };
    }

    private static Optional<StatementOutcome> finalOutcome(String providerStatus) {
        return switch (providerStatus) {
            case "APPROVED" -> Optional.of(StatementOutcome.APPROVED);
            case "DECLINED" -> Optional.of(StatementOutcome.DECLINED);
            case "FAILED" -> Optional.of(StatementOutcome.FAILED);
            default -> Optional.empty();
        };
    }

    private static @Nullable ReconcilablePayment paymentOf(String reference, Map<UUID, ReconcilablePayment> payments) {
        try {
            return payments.get(UUID.fromString(reference));
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }

    private static Match discrepancy(String reference, @Nullable ReconcilablePayment payment, List<Line> lines,
            ItemOutcome outcome, String detail) {
        return match(reference, payment, lines, outcome, ReviewStatus.OPEN, null, detail);
    }

    private static Match match(String reference, @Nullable ReconcilablePayment payment, List<Line> lines,
            ItemOutcome outcome, ReviewStatus review, @Nullable StatementOutcome settle, String detail) {
        Line line = lines.isEmpty() ? null : lines.getFirst();
        ItemResult result = new ItemResult(reference, payment == null ? null : payment.id(), outcome, review,
                payment == null ? null : payment.status().name(),
                payment == null ? null : payment.amount(),
                payment == null ? null : payment.currency().name(),
                line == null ? null : line.providerPaymentId(),
                line == null ? null : line.status(),
                line == null ? null : line.amount(),
                line == null ? null : line.currency(),
                lines.size(), detail);
        return new Match(result, settle, lines);
    }

    private static String reason(Line line) {
        return line.reasonCode() == null ? "" : " (" + line.reasonCode() + ")";
    }

    private static String amount(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
