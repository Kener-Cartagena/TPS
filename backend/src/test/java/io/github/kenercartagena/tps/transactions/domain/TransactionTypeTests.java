package io.github.kenercartagena.tps.transactions.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Which accounts each type uses, pinned exactly: the same rule as the database constraint
 * {@code ck_transactions_accounts} (migration {@code V7}).
 */
class TransactionTypeTests {

    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();

    @Test
    void aDepositOnlyHasADestination() {
        assertThat(TransactionType.DEPOSIT.acceptsAccounts(null, A)).isTrue();
        assertThat(TransactionType.DEPOSIT.acceptsAccounts(A, null)).isFalse();
        assertThat(TransactionType.DEPOSIT.acceptsAccounts(A, B)).isFalse();
        assertThat(TransactionType.DEPOSIT.acceptsAccounts(null, null)).isFalse();
    }

    @Test
    void aWithdrawalOnlyHasASource() {
        assertThat(TransactionType.WITHDRAWAL.acceptsAccounts(A, null)).isTrue();
        assertThat(TransactionType.WITHDRAWAL.acceptsAccounts(null, A)).isFalse();
        assertThat(TransactionType.WITHDRAWAL.acceptsAccounts(A, B)).isFalse();
        assertThat(TransactionType.WITHDRAWAL.acceptsAccounts(null, null)).isFalse();
    }

    @Test
    void aTransferHasTwoDifferentAccounts() {
        assertThat(TransactionType.TRANSFER.acceptsAccounts(A, B)).isTrue();
        assertThat(TransactionType.TRANSFER.acceptsAccounts(A, A)).isFalse();
        assertThat(TransactionType.TRANSFER.acceptsAccounts(A, null)).isFalse();
        assertThat(TransactionType.TRANSFER.acceptsAccounts(null, B)).isFalse();
    }

    /** The accounts of any original, swapped. */
    @Test
    void aReversalHasAtLeastOneAccountAndNeverTheSameTwice() {
        assertThat(TransactionType.REVERSAL.acceptsAccounts(A, null)).isTrue();
        assertThat(TransactionType.REVERSAL.acceptsAccounts(null, A)).isTrue();
        assertThat(TransactionType.REVERSAL.acceptsAccounts(A, B)).isTrue();
        assertThat(TransactionType.REVERSAL.acceptsAccounts(A, A)).isFalse();
        assertThat(TransactionType.REVERSAL.acceptsAccounts(null, null)).isFalse();
    }
}
