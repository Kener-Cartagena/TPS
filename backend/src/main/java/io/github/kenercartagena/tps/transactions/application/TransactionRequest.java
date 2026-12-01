package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.shared.money.Money;
import io.github.kenercartagena.tps.transactions.domain.RequestFingerprint;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.github.kenercartagena.tps.transactions.domain.TransactionType;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A financial operation to process: what the client asked for.
 *
 * @param sourceAccountId       account debited (money out), if the type has one
 * @param destinationAccountId  account credited (money in), if the type has one
 * @param reversedTransactionId the transaction a reversal undoes; only for reversals
 * @param description           optional note of the client, stripped; for a reversal, its
 *                              reason (required)
 */
public record TransactionRequest(
        TransactionType type,
        Money amount,
        @Nullable UUID sourceAccountId,
        @Nullable UUID destinationAccountId,
        @Nullable UUID reversedTransactionId,
        @Nullable String description) {

    public TransactionRequest {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(amount, "amount");
        if (!type.acceptsAccounts(sourceAccountId, destinationAccountId)) {
            throw new IllegalArgumentException("Wrong accounts for a " + type);
        }
        if ((type == TransactionType.REVERSAL) != (reversedTransactionId != null)) {
            throw new IllegalArgumentException("Only a reversal, and every reversal, has an original");
        }
        description = description == null ? null : description.strip();
        if (type == TransactionType.REVERSAL && (description == null || description.isEmpty())) {
            throw new IllegalArgumentException("A reversal must give its reason");
        }
    }

    /** Money enters the account. */
    public static TransactionRequest deposit(UUID accountId, Money amount, @Nullable String description) {
        return new TransactionRequest(TransactionType.DEPOSIT, amount, null, accountId, null, description);
    }

    /** Money leaves the account. */
    public static TransactionRequest withdrawal(UUID accountId, Money amount,
            @Nullable String description) {
        return new TransactionRequest(TransactionType.WITHDRAWAL, amount, accountId, null, null, description);
    }

    /** Money moves from the source account to a different destination account. */
    public static TransactionRequest transfer(UUID sourceAccountId, UUID destinationAccountId,
            Money amount, @Nullable String description) {
        return new TransactionRequest(TransactionType.TRANSFER, amount, sourceAccountId,
                destinationAccountId, null, description);
    }

    /**
     * Undoes the original: the same amount, between the same accounts, in the other
     * direction. Built from the stored original, whose request never changes, so retrying
     * gives the same request (and fingerprint).
     */
    static TransactionRequest reversalOf(Transaction original, String reason) {
        return new TransactionRequest(TransactionType.REVERSAL, original.getAmount(),
                original.getDestinationAccountId(), original.getSourceAccountId(), original.getId(),
                reason);
    }

    /** The customer accounts the operation uses. */
    public Set<UUID> accountIds() {
        Set<UUID> ids = new LinkedHashSet<>();
        if (sourceAccountId != null) {
            ids.add(sourceAccountId);
        }
        if (destinationAccountId != null) {
            ids.add(destinationAccountId);
        }
        return ids;
    }

    /**
     * Identifies what was asked, to tell a retry from a different request with the same key.
     *
     * <p>The original of a reversal is appended only when there is one: the fingerprints of
     * the other types stay exactly as Phase 4 stored them, so a retry of a request made
     * before the upgrade is still recognized.
     */
    public RequestFingerprint fingerprint() {
        String amountText = amount.toPlainString();
        return reversedTransactionId == null
                ? RequestFingerprint.of(type, amountText, amount.currency(), sourceAccountId,
                        destinationAccountId, description)
                : RequestFingerprint.of(type, amountText, amount.currency(), sourceAccountId,
                        destinationAccountId, description, reversedTransactionId);
    }
}
