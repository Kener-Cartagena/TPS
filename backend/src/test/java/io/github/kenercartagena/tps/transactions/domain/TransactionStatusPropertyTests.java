package io.github.kenercartagena.tps.transactions.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.transactions.TransactionStatus;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;

/**
 * The lifecycle of a transaction, walked at random: whatever path a transaction takes
 * through {@link TransactionStatus#canChangeTo}, it ends, it never comes back to a status
 * it left, and money only moves back after it moved.
 *
 * <p>Each generated list of statuses is read as a sequence of attempts from
 * {@code CREATED}; only the changes the lifecycle allows are applied, like the entity does.
 */
class TransactionStatusPropertyTests {

    /** No cycles: no allowed path visits a status twice, so every transaction ends. */
    @Property
    void noPathVisitsAStatusTwice(@ForAll @Size(max = 30) List<TransactionStatus> attempts) {
        List<TransactionStatus> path = walk(attempts);

        assertThat(path).doesNotHaveDuplicates();
        assertThat(path).hasSizeLessThanOrEqualTo(5);
    }

    /** Once a transaction is processed, its outcome is final, except a reversal of COMPLETED. */
    @Property
    void aProcessedTransactionOnlyMovesOnByBeingReversed(@ForAll @Size(max = 30) List<TransactionStatus> attempts) {
        List<TransactionStatus> path = walk(attempts);

        for (int i = 0; i < path.size() - 1; i++) {
            if (path.get(i).isProcessed()) {
                assertThat(path.get(i)).isEqualTo(TransactionStatus.COMPLETED);
                assertThat(path.get(i + 1)).isEqualTo(TransactionStatus.REVERSED);
            }
        }
    }

    /** REVERSED means money moved and moved back: it is only reached through COMPLETED. */
    @Property
    void onlyACompletedTransactionIsEverReversed(@ForAll @Size(max = 30) List<TransactionStatus> attempts) {
        List<TransactionStatus> path = walk(attempts);

        int reversed = path.indexOf(TransactionStatus.REVERSED);
        if (reversed >= 0) {
            assertThat(path.get(reversed - 1)).isEqualTo(TransactionStatus.COMPLETED);
        }
        assertThat(path.getFirst()).isEqualTo(TransactionStatus.CREATED);
        assertThat(path.subList(1, path.size())).doesNotContain(TransactionStatus.CREATED);
    }

    /** The statuses with no way out are exactly the final outcomes. */
    @Property
    void aStatusWithNoWayOutIsAFinalOutcome(@ForAll TransactionStatus status) {
        boolean hasWayOut = Arrays.stream(TransactionStatus.values()).anyMatch(status::canChangeTo);

        assertThat(hasWayOut).isEqualTo(!status.isProcessed() || status == TransactionStatus.COMPLETED);
        assertThat(status.canChangeTo(status)).as("a status never changes to itself").isFalse();
    }

    private static List<TransactionStatus> walk(List<TransactionStatus> attempts) {
        List<TransactionStatus> path = new ArrayList<>(List.of(TransactionStatus.CREATED));
        for (TransactionStatus target : attempts) {
            if (path.getLast().canChangeTo(target)) {
                path.add(target);
            }
        }
        return path;
    }
}
