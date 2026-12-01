package io.github.kenercartagena.tps.transactions.domain;

import static io.github.kenercartagena.tps.transactions.domain.TransactionStatus.COMPLETED;
import static io.github.kenercartagena.tps.transactions.domain.TransactionStatus.CREATED;
import static io.github.kenercartagena.tps.transactions.domain.TransactionStatus.PROCESSING;
import static io.github.kenercartagena.tps.transactions.domain.TransactionStatus.REJECTED;
import static io.github.kenercartagena.tps.transactions.domain.TransactionStatus.REVERSED;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Kind of financial operation. The type decides which accounts a transaction uses, which
 * statuses it goes through and whether it can be reversed. Payments arrive in Phase 6.
 */
public enum TransactionType {

    /** Cash deposited at a branch: money enters the destination account. */
    DEPOSIT(true),
    /** Cash withdrawn at a branch: money leaves the source account. */
    WITHDRAWAL(true),
    /** Money moves from one customer account (the source) to another (the destination). */
    TRANSFER(true),
    /**
     * Undoes a completed deposit, withdrawal or transfer by moving its amount back: its
     * accounts are those of the original, swapped. A reversal itself cannot be reversed.
     */
    REVERSAL(false);

    private final boolean reversible;
    private final Set<TransactionStatus> statuses;

    TransactionType(boolean reversible) {
        this.reversible = reversible;
        this.statuses = EnumSet.of(CREATED, PROCESSING, COMPLETED, REJECTED);
        if (reversible) {
            statuses.add(REVERSED);
        }
    }

    /**
     * Whether a transaction of this type can have these accounts (debited source,
     * credited destination; {@code null} means "no customer account on that side"):
     *
     * <ul>
     *   <li>a deposit: only a destination;</li>
     *   <li>a withdrawal: only a source;</li>
     *   <li>a transfer: both, and different;</li>
     *   <li>a reversal: those of its original, swapped: at least one, never the same twice.</li>
     * </ul>
     */
    public boolean acceptsAccounts(@Nullable UUID source, @Nullable UUID destination) {
        return switch (this) {
            case DEPOSIT -> source == null && destination != null;
            case WITHDRAWAL -> source != null && destination == null;
            case TRANSFER -> source != null && destination != null && !source.equals(destination);
            case REVERSAL -> (source != null || destination != null) && !Objects.equals(source, destination);
        };
    }

    /** Whether a completed transaction of this type can be undone by a reversal. */
    public boolean isReversible() {
        return reversible;
    }

    /** Whether a transaction of this type can ever be in the status. */
    public boolean uses(TransactionStatus status) {
        return statuses.contains(status);
    }
}
