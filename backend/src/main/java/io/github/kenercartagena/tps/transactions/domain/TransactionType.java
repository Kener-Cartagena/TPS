package io.github.kenercartagena.tps.transactions.domain;

import static io.github.kenercartagena.tps.transactions.TransactionStatus.COMPLETED;
import static io.github.kenercartagena.tps.transactions.TransactionStatus.CREATED;
import static io.github.kenercartagena.tps.transactions.TransactionStatus.FAILED;
import static io.github.kenercartagena.tps.transactions.TransactionStatus.PENDING;
import static io.github.kenercartagena.tps.transactions.TransactionStatus.PROCESSING;
import static io.github.kenercartagena.tps.transactions.TransactionStatus.REJECTED;
import static io.github.kenercartagena.tps.transactions.TransactionStatus.REVERSED;

import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Kind of financial operation. The type decides which accounts a transaction uses, which
 * statuses it goes through, whether it waits for a provider, and whether it can be
 * reversed.
 */
public enum TransactionType {

    /** Cash deposited at a branch: money enters the destination account. */
    DEPOSIT(true, false),
    /** Cash withdrawn at a branch: money leaves the source account. */
    WITHDRAWAL(true, false),
    /** Money moves from one customer account (the source) to another (the destination). */
    TRANSFER(true, false),
    /**
     * Undoes a completed deposit, withdrawal or transfer by moving its amount back: its
     * accounts are those of the original, swapped. A reversal itself cannot be reversed.
     */
    REVERSAL(false, false),
    /**
     * Money leaves the source account to a beneficiary outside TPS, through a payment
     * provider. Its amount is held while the provider processes it ({@code PENDING}). A
     * payment cannot be reversed: once the provider paid, undoing it is a refund at the
     * provider, not a movement inside TPS.
     */
    PAYMENT(false, true);

    private final boolean reversible;
    private final boolean settlesLater;
    private final Set<TransactionStatus> statuses;

    TransactionType(boolean reversible, boolean settlesLater) {
        this.reversible = reversible;
        this.settlesLater = settlesLater;
        this.statuses = EnumSet.of(CREATED, PROCESSING, COMPLETED, REJECTED);
        if (reversible) {
            statuses.add(REVERSED);
        }
        if (settlesLater) {
            statuses.add(PENDING);
            statuses.add(FAILED);
        }
    }

    /**
     * Whether a transaction of this type can have these accounts (debited source,
     * credited destination; {@code null} means "no customer account on that side"):
     *
     * <ul>
     *   <li>a deposit: only a destination;</li>
     *   <li>a withdrawal or a payment: only a source;</li>
     *   <li>a transfer: both, and different;</li>
     *   <li>a reversal: those of its original, swapped: at least one, never the same twice.</li>
     * </ul>
     */
    public boolean acceptsAccounts(@Nullable UUID source, @Nullable UUID destination) {
        return switch (this) {
            case DEPOSIT -> source == null && destination != null;
            case WITHDRAWAL, PAYMENT -> source != null && destination == null;
            case TRANSFER -> source != null && destination != null && !source.equals(destination);
            case REVERSAL -> (source != null || destination != null) && !Objects.equals(source, destination);
        };
    }

    /** Whether a completed transaction of this type can be undone by a reversal. */
    public boolean isReversible() {
        return reversible;
    }

    /**
     * Whether the money moves later, when something outside TPS (a payment provider)
     * confirms it. Until then the transaction is {@code PENDING} and its amount is held;
     * it can also end {@code FAILED}, if the provider will not process it.
     */
    public boolean settlesLater() {
        return settlesLater;
    }

    /** Whether a transaction of this type can ever be in the status. */
    public boolean uses(TransactionStatus status) {
        return statuses.contains(status);
    }
}
