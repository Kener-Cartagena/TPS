package io.github.kenercartagena.tps.payments.domain;

import io.github.kenercartagena.tps.transactions.Beneficiary;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

/**
 * What the payments module knows about a payment, besides its transaction (whose id it
 * shares): who is paid, through which provider, what the provider answered, and when to
 * ask it again. Schema: migration {@code V8}.
 *
 * <p>The beneficiary and the provider never change. While the transaction is
 * {@code PENDING}, {@code nextAttemptAt} says when the provider is asked (again); it is
 * {@code null} once the payment has its final answer, or when the retries ran out
 * ({@code retriesExhausted}): then the money stays on hold until someone resolves it.
 */
@Entity
@Table(name = "payments")
@DynamicUpdate
public class Payment {

    public static final int MAX_PROVIDER_REFERENCE_LENGTH = 64;
    public static final int MAX_PROVIDER_CODE_LENGTH = 50;

    /** The id of its transaction; also its reference at the provider. */
    @Id
    private UUID transactionId;

    @Column(nullable = false, length = Beneficiary.MAX_NAME_LENGTH, updatable = false)
    private String beneficiaryName;

    @Column(nullable = false, length = 34, updatable = false)
    private String beneficiaryAccount;

    @Column(nullable = false, length = 30, updatable = false)
    private String provider;

    /** The provider's own id of the payment, once it answered with one. */
    @Column(length = MAX_PROVIDER_REFERENCE_LENGTH)
    private @Nullable String providerReference;

    /** The provider's reason of a decline or a failure. */
    @Column(length = MAX_PROVIDER_CODE_LENGTH)
    private @Nullable String providerCode;

    @Column(nullable = false)
    private int attempts;

    private @Nullable Instant nextAttemptAt;

    @Column(nullable = false)
    private boolean retriesExhausted;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    /** Wrapper type: {@code null} tells Spring Data a new payment (its id is assigned) apart. */
    @Version
    private @Nullable Long version;

    /** For JPA only. */
    protected Payment() {
    }

    private Payment(UUID transactionId, Beneficiary beneficiary, String provider,
            @Nullable Instant firstAttemptAt, Instant now) {
        this.transactionId = Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(beneficiary, "beneficiary");
        this.beneficiaryName = beneficiary.name();
        this.beneficiaryAccount = beneficiary.accountNumber();
        this.provider = Objects.requireNonNull(provider, "provider");
        this.nextAttemptAt = firstAttemptAt;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /**
     * The payment of a transaction just recorded.
     *
     * @param firstAttemptAt when the provider is asked, if the transaction is
     *                       {@code PENDING}; {@code null} if it was rejected (the provider
     *                       is never asked)
     */
    public static Payment create(UUID transactionId, Beneficiary beneficiary, String provider,
            @Nullable Instant firstAttemptAt, Instant now) {
        return new Payment(transactionId, beneficiary, provider, firstAttemptAt, now);
    }

    /**
     * Counts a call to the provider and keeps what it answered about the payment.
     *
     * @param providerReference the provider's id of the payment, if it gave one
     * @param providerCode      the provider's reason, for a decline or a failure
     * @return the number of this attempt, from 1
     */
    public int recordAttempt(@Nullable String providerReference, @Nullable String providerCode, Instant now) {
        attempts++;
        if (providerReference != null) {
            this.providerReference = providerReference;
        }
        if (providerCode != null) {
            this.providerCode = providerCode;
        }
        this.updatedAt = now;
        return attempts;
    }

    /**
     * Asks the provider again at the given time, or never if it is {@code null}: the
     * retries ran out, and the payment needs attention.
     */
    public void retryAt(@Nullable Instant next, Instant now) {
        this.nextAttemptAt = next;
        this.retriesExhausted = next == null;
        this.updatedAt = now;
    }

    /** The payment has its final answer: the provider is not asked again. */
    public void finish(Instant now) {
        this.nextAttemptAt = null;
        this.updatedAt = now;
    }

    /**
     * The payment got its final answer from the provider's statement instead of a call:
     * keeps what the statement says about it, and the provider is not asked again.
     *
     * @param providerReference the provider's id of the payment, if it is not known yet
     * @param providerCode      the provider's reason, for a decline or a failure
     */
    public void settleFromStatement(@Nullable String providerReference, @Nullable String providerCode,
            Instant now) {
        if (this.providerReference == null && providerReference != null) {
            this.providerReference = providerReference;
        }
        if (providerCode != null) {
            this.providerCode = providerCode;
        }
        finish(now);
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public Beneficiary getBeneficiary() {
        return new Beneficiary(beneficiaryName, beneficiaryAccount);
    }

    public String getProvider() {
        return provider;
    }

    public @Nullable String getProviderReference() {
        return providerReference;
    }

    public @Nullable String getProviderCode() {
        return providerCode;
    }

    public int getAttempts() {
        return attempts;
    }

    public @Nullable Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public boolean isRetriesExhausted() {
        return retriesExhausted;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
