package io.github.kenercartagena.tps.transactions.application;

import io.github.kenercartagena.tps.shared.money.Money;
import io.github.kenercartagena.tps.transactions.Beneficiary;
import io.github.kenercartagena.tps.transactions.domain.RequestFingerprint;
import io.github.kenercartagena.tps.transactions.domain.Transaction;
import io.github.kenercartagena.tps.transactions.domain.TransactionType;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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
 * @param beneficiary           who a payment goes to, outside TPS; only for payments. Part
 *                              of the fingerprint, not of the transaction: the payments
 *                              module stores it
 */
public record TransactionRequest(
        TransactionType type,
        Money amount,
        @Nullable UUID sourceAccountId,
        @Nullable UUID destinationAccountId,
        @Nullable UUID reversedTransactionId,
        @Nullable String description,
        @Nullable Beneficiary beneficiary) {

    public TransactionRequest {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(amount, "amount");
        if (!type.acceptsAccounts(sourceAccountId, destinationAccountId)) {
            throw new IllegalArgumentException("Wrong accounts for a " + type);
        }
        if ((type == TransactionType.REVERSAL) != (reversedTransactionId != null)) {
            throw new IllegalArgumentException("Only a reversal, and every reversal, has an original");
        }
        if ((type == TransactionType.PAYMENT) != (beneficiary != null)) {
            throw new IllegalArgumentException("Only a payment, and every payment, has a beneficiary");
        }
        description = description == null ? null : description.strip();
        if (type == TransactionType.REVERSAL && (description == null || description.isEmpty())) {
            throw new IllegalArgumentException("A reversal must give its reason");
        }
    }

    /** Money enters the account. */
    public static TransactionRequest deposit(UUID accountId, Money amount, @Nullable String description) {
        return new TransactionRequest(TransactionType.DEPOSIT, amount, null, accountId, null, description, null);
    }

    /** Money leaves the account. */
    public static TransactionRequest withdrawal(UUID accountId, Money amount,
            @Nullable String description) {
        return new TransactionRequest(TransactionType.WITHDRAWAL, amount, accountId, null, null, description,
                null);
    }

    /** Money moves from the source account to a different destination account. */
    public static TransactionRequest transfer(UUID sourceAccountId, UUID destinationAccountId,
            Money amount, @Nullable String description) {
        return new TransactionRequest(TransactionType.TRANSFER, amount, sourceAccountId,
                destinationAccountId, null, description, null);
    }

    /** Money leaves the account to a beneficiary outside TPS, through a provider. */
    public static TransactionRequest payment(UUID sourceAccountId, Money amount, Beneficiary beneficiary,
            @Nullable String description) {
        return new TransactionRequest(TransactionType.PAYMENT, amount, sourceAccountId, null, null,
                description, beneficiary);
    }

    /**
     * Undoes the original: the same amount, between the same accounts, in the other
     * direction. Built from the stored original, whose request never changes, so retrying
     * gives the same request (and fingerprint).
     */
    static TransactionRequest reversalOf(Transaction original, String reason) {
        return new TransactionRequest(TransactionType.REVERSAL, original.getAmount(),
                original.getDestinationAccountId(), original.getSourceAccountId(), original.getId(),
                reason, null);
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
     * <p>The original of a reversal and the beneficiary of a payment are appended only when
     * there is one: the fingerprints of the other types stay exactly as Phase 4 stored
     * them, so a retry of a request made before an upgrade is still recognized.
     */
    public RequestFingerprint fingerprint() {
        List<@Nullable Object> parts = new ArrayList<>(List.of(type, amount.toPlainString(),
                amount.currency()));
        parts.add(sourceAccountId);
        parts.add(destinationAccountId);
        parts.add(description);
        if (reversedTransactionId != null) {
            parts.add(reversedTransactionId);
        }
        if (beneficiary != null) {
            parts.add(beneficiary.name());
            parts.add(beneficiary.accountNumber());
        }
        return RequestFingerprint.of(parts.toArray());
    }
}
