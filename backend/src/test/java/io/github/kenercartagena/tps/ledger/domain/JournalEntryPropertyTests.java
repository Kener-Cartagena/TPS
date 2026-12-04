package io.github.kenercartagena.tps.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kenercartagena.tps.ledger.EntryDirection;
import io.github.kenercartagena.tps.ledger.JournalEntryRequest;
import io.github.kenercartagena.tps.ledger.JournalLine;
import io.github.kenercartagena.tps.ledger.LedgerAccountType;
import io.github.kenercartagena.tps.shared.error.BusinessRuleViolationException;
import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.shared.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.statistics.Statistics;

/**
 * Double-entry bookkeeping under random journal entries ({@link JournalEntry#post}),
 * without a database. Most generated entries are balanced; some are off by a cent, and
 * many would overdraw a customer. Whatever the sequence:
 *
 * <ul>
 *   <li>an entry is posted exactly when it is balanced and leaves no customer below zero;</li>
 *   <li>a refused entry changes no balance;</li>
 *   <li>what the debit-normal accounts hold equals what the credit-normal accounts hold
 *       (the trial balance is zero);</li>
 *   <li>the running balance of the last posting of an account is its balance.</li>
 * </ul>
 */
class JournalEntryPropertyTests {

    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
    private static final int ACCOUNTS = 5;

    @Property(tries = 500)
    void theBooksAlwaysBalance(@ForAll("entries") List<List<Line>> entries) {
        Books books = new Books();

        for (List<Line> lines : entries) {
            Map<UUID, Money> before = books.balances();
            boolean expectedToPost = books.wouldAccept(lines);

            boolean posted = books.post(lines);

            assertThat(posted).as("posted %s", lines).isEqualTo(expectedToPost);
            Statistics.label("outcome").collect(posted ? "posted" : "refused");
            if (!posted) {
                assertThat(books.balances()).as("balances after a refused entry").isEqualTo(before);
            }
            assertThat(books.trialBalance()).as("debit-normal minus credit-normal balances").isZero();
            assertThat(books.customersBelowZero()).isEmpty();
        }
        // A test where (almost) everything is refused would prove nothing: both outcomes
        // must be common.
        Statistics.label("outcome").coverage(coverage -> {
            coverage.check("posted").percentage(percent -> percent > 25);
            coverage.check("refused").percentage(percent -> percent > 10);
        });
    }

    // ---- The books -----------------------------------------------------------------

    /**
     * Account 0 is cash (an ASSET that may go negative, like a settlement account); account
     * 1 is capital (EQUITY); the others are customers (LIABILITY, never below zero).
     */
    private static final class Books {

        private final List<UUID> ids = new ArrayList<>();
        private final Map<UUID, LedgerAccount> accounts = new LinkedHashMap<>();

        Books() {
            for (int i = 0; i < ACCOUNTS; i++) {
                LedgerAccountType type = i == 0 ? LedgerAccountType.ASSET
                        : i == 1 ? LedgerAccountType.EQUITY : LedgerAccountType.LIABILITY;
                UUID id = UUID.randomUUID();
                ids.add(id);
                accounts.put(id, LedgerAccount.open("ACCOUNT-" + i, "Account " + i, type, Currency.HNL,
                        i < 2, NOW));
            }
        }

        boolean post(List<Line> lines) {
            List<JournalLine> journalLines = lines.stream()
                    .map(line -> new JournalLine(ids.get(line.account()), line.direction(), hnl(line.cents())))
                    .toList();
            try {
                JournalEntry entry = JournalEntry.post(
                        new JournalEntryRequest("Generated entry", null, null, journalLines), accounts, NOW);
                Map<UUID, Money> lastRunningBalance = new HashMap<>();
                entry.getPostings().forEach(posting ->
                        lastRunningBalance.put(posting.getLedgerAccountId(), posting.getBalanceAfter()));
                lastRunningBalance.forEach((id, balance) ->
                        assertThat(accounts.get(id).getBalance()).as("running balance").isEqualTo(balance));
                return true;
            } catch (BusinessRuleViolationException refused) {
                return false;
            }
        }

        /** The rules, written again independently: balanced, and no customer below zero. */
        boolean wouldAccept(List<Line> lines) {
            long debits = lines.stream().filter(l -> l.direction() == EntryDirection.DEBIT).mapToLong(Line::cents).sum();
            long credits = lines.stream().filter(l -> l.direction() == EntryDirection.CREDIT).mapToLong(Line::cents).sum();
            if (lines.size() < 2 || debits != credits) {
                return false;
            }
            Map<Integer, Long> after = new HashMap<>();
            for (Line line : lines) {
                LedgerAccount account = accounts.get(ids.get(line.account()));
                long current = after.computeIfAbsent(line.account(),
                        i -> account.getBalance().amount().movePointRight(2).longValueExact());
                long effect = line.direction() == account.getType().normalSide() ? line.cents() : -line.cents();
                after.put(line.account(), current + effect);
            }
            return after.entrySet().stream().allMatch(e -> e.getKey() < 2 || e.getValue() >= 0);
        }

        Map<UUID, Money> balances() {
            Map<UUID, Money> balances = new LinkedHashMap<>();
            accounts.forEach((id, account) -> balances.put(id, account.getBalance()));
            return balances;
        }

        BigDecimal trialBalance() {
            return accounts.values().stream()
                    .map(account -> account.getType().normalSide() == EntryDirection.DEBIT
                            ? account.getBalance().amount() : account.getBalance().amount().negate())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        List<LedgerAccount> customersBelowZero() {
            return accounts.values().stream()
                    .filter(account -> !account.isNegativeBalanceAllowed() && account.getBalance().isNegative())
                    .toList();
        }
    }

    // ---- Generators ----------------------------------------------------------------

    /** One line: an account (by index), a direction, a positive amount in cents. */
    record Line(int account, EntryDirection direction, long cents) {
    }

    @Provide
    Arbitrary<List<List<Line>>> entries() {
        return entry().list().ofMaxSize(40);
    }

    /**
     * Mostly balanced entries made of one to three movements (a debit and a credit of the
     * same amount); one in five has a line off by a cent.
     */
    private Arbitrary<List<Line>> entry() {
        Arbitrary<List<Line>> movement = Combinators.combine(
                        Arbitraries.integers().between(0, ACCOUNTS - 1),
                        Arbitraries.integers().between(0, ACCOUNTS - 1),
                        Arbitraries.longs().between(1, 500_000))
                .as((from, to, cents) -> List.of(
                        new Line(from, EntryDirection.DEBIT, cents),
                        new Line(to, EntryDirection.CREDIT, cents)));
        Arbitrary<List<Line>> balanced = movement.list().ofMinSize(1).ofMaxSize(3)
                .map(movements -> movements.stream().flatMap(List::stream).toList());
        return Combinators.combine(balanced, Arbitraries.integers().between(0, 4))
                .as((lines, dice) -> dice == 0 ? offByACent(lines) : lines);
    }

    private static List<Line> offByACent(List<Line> lines) {
        List<Line> changed = new ArrayList<>(lines);
        Line first = changed.getFirst();
        changed.set(0, new Line(first.account(), first.direction(), first.cents() + 1));
        return changed;
    }

    private static Money hnl(long cents) {
        return Money.of(BigDecimal.valueOf(cents, 2), Currency.HNL);
    }
}
