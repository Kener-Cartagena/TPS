package io.github.kenercartagena.tps.transactions.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Which accounts and statuses each type uses, pinned exactly: the same rules as the
 * database constraints {@code ck_transactions_accounts} and
 * {@code ck_transactions_payment_statuses} (migrations {@code V7} and {@code V8}).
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

    @Test
    void aPaymentOnlyHasASourceItsBeneficiaryIsOutsideTps() {
        assertThat(TransactionType.PAYMENT.acceptsAccounts(A, null)).isTrue();
        assertThat(TransactionType.PAYMENT.acceptsAccounts(null, A)).isFalse();
        assertThat(TransactionType.PAYMENT.acceptsAccounts(A, B)).isFalse();
    }

    @Test
    void onlyAPaymentSettlesLaterAndNoPaymentIsReversible() {
        for (TransactionType type : TransactionType.values()) {
            boolean payment = type == TransactionType.PAYMENT;
            assertThat(type.settlesLater()).as("%s settles later", type).isEqualTo(payment);
            assertThat(type.uses(TransactionStatus.PENDING)).as("%s can be PENDING", type).isEqualTo(payment);
            assertThat(type.uses(TransactionStatus.FAILED)).as("%s can be FAILED", type).isEqualTo(payment);
        }
        assertThat(TransactionType.PAYMENT.isReversible()).isFalse();
        assertThat(TransactionType.PAYMENT.uses(TransactionStatus.REVERSED)).isFalse();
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
