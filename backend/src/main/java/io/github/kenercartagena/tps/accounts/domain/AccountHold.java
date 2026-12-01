package io.github.kenercartagena.tps.accounts.domain;

import io.github.kenercartagena.tps.shared.money.Currency;
import io.github.kenercartagena.tps.shared.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

/**
 * Money of an account reserved for an operation that completes later (a payment waiting for
 * its provider): it stays in the ledger balance, but it is not available, so it cannot be
 * spent twice. Schema: migration {@code V8}.
 *
 * <p>The available balance of an account is its ledger balance minus its {@code ACTIVE}
 * holds. A hold ends exactly once, {@link #capture captured} or {@link #release released},
 * and never changes again.
 */
@Entity
@Table(name = "account_holds")
@DynamicUpdate
public class AccountHold {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, updatable = false)
    private UUID accountId;

    /** The operation the money is reserved for; one hold per operation. */
    @Column(nullable = false, updatable = false)
    private UUID transactionId;

    @Column(nullable = false, precision = 19, scale = 2, updatable = false)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 3, updatable = false)
    private Currency currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private HoldStatus status;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    /** When it was captured or released. */
    private @Nullable Instant resolvedAt;

    /** For JPA only. */
    protected AccountHold() {
    }

    private AccountHold(UUID accountId, UUID transactionId, Money amount, Instant now) {
        Objects.requireNonNull(amount, "amount");
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A hold must be positive");
        }
        this.accountId = Objects.requireNonNull(accountId, "accountId");
        this.transactionId = Objects.requireNonNull(transactionId, "transactionId");
        this.amount = amount.amount();
        this.currency = amount.currency();
        this.status = HoldStatus.ACTIVE;
        this.createdAt = now;
    }

    /** A new {@code ACTIVE} hold of the amount, for the operation. */
    public static AccountHold place(UUID accountId, UUID transactionId, Money amount, Instant now) {
        return new AccountHold(accountId, transactionId, amount, now);
    }

    /** {@code ACTIVE → CAPTURED}: the operation completed and the money left the account. */
    public void capture(Instant now) {
        resolve(HoldStatus.CAPTURED, now);
    }

    /** {@code ACTIVE → RELEASED}: the operation did not complete; the money is available again. */
    public void release(Instant now) {
        resolve(HoldStatus.RELEASED, now);
    }

    private void resolve(HoldStatus target, Instant now) {
        if (status != HoldStatus.ACTIVE) {
            throw new IllegalStateException("The hold of transaction %s is already %s"
                    .formatted(transactionId, status));
        }
        this.status = target;
        this.resolvedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public Money getAmount() {
        return Money.of(amount, currency);
    }

    public HoldStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public @Nullable Instant getResolvedAt() {
        return resolvedAt;
    }
}
