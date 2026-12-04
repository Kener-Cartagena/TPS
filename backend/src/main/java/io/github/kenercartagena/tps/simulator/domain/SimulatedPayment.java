package io.github.kenercartagena.tps.simulator.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;

/**
 * A payment as the simulated provider records it, identified by the client's reference:
 * sending the same reference again is the same payment (a retry), never a second one.
 * Schema: migration {@code V9}.
 *
 * <p>Its {@link Scenario} decides how each call is answered ({@link #call}); its status is
 * {@code null} while nothing was decided (the provider failed before processing it), and
 * once final it never changes.
 */
@Entity
@Table(name = "simulator_payments")
@DynamicUpdate
public class SimulatedPayment {

    /** The client's reference: its own id of the payment. */
    @Id
    private String reference;

    /** The provider's id of the payment, given to the client. */
    @Column(nullable = false, updatable = false)
    private UUID paymentId;

    @Column(nullable = false, precision = 19, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(nullable = false, length = 100, updatable = false)
    private String beneficiaryName;

    @Column(nullable = false, length = 34, updatable = false)
    private String beneficiaryAccount;

    @Column(length = 200, updatable = false)
    private @Nullable String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private Scenario scenario;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private @Nullable SimulatedStatus status;

    @Column(length = 50)
    private @Nullable String reasonCode;

    /** How many times the client sent it. */
    @Column(nullable = false)
    private int calls;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    /** Wrapper type: {@code null} tells Spring Data a new payment (its id is assigned) apart. */
    @Version
    private @Nullable Long version;

    /** For JPA only. */
    protected SimulatedPayment() {
    }

    private SimulatedPayment(String reference, BigDecimal amount, String currency, String beneficiaryName,
            String beneficiaryAccount, @Nullable String description, Instant now) {
        this.reference = Objects.requireNonNull(reference, "reference");
        this.paymentId = UUID.randomUUID();
        this.amount = Objects.requireNonNull(amount, "amount");
        this.currency = Objects.requireNonNull(currency, "currency");
        this.beneficiaryName = Objects.requireNonNull(beneficiaryName, "beneficiaryName");
        this.beneficiaryAccount = Objects.requireNonNull(beneficiaryAccount, "beneficiaryAccount");
        this.description = description;
        this.scenario = Scenario.of(beneficiaryAccount);
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** A payment received for the first time. */
    public static SimulatedPayment receive(String reference, BigDecimal amount, String currency,
            String beneficiaryName, String beneficiaryAccount, @Nullable String description, Instant now) {
        return new SimulatedPayment(reference, amount, currency, beneficiaryName, beneficiaryAccount,
                description, now);
    }

    /** Whether a call with this reference asks for the same payment (and is not a reused reference). */
    public boolean isSameRequest(BigDecimal amount, String currency, String beneficiaryAccount) {
        return this.amount.compareTo(amount) == 0 && this.currency.equals(currency)
                && this.beneficiaryAccount.equals(beneficiaryAccount);
    }

    /** One call of the client for this payment, answered as its scenario says. */
    public CallResult call(Instant now) {
        calls++;
        updatedAt = now;
        return switch (scenario) {
            case APPROVE -> decide(SimulatedStatus.APPROVED, null);
            case DECLINE -> decide(SimulatedStatus.DECLINED, "BENEFICIARY_ACCOUNT_CLOSED");
            case PENDING_THEN_APPROVE -> {
                status = status == null ? SimulatedStatus.PENDING : SimulatedStatus.APPROVED;
                yield CallResult.ANSWER;
            }
            case SLOW_FIRST_ANSWER -> {
                decide(SimulatedStatus.APPROVED, null);
                yield calls == 1 ? CallResult.LATE_ANSWER : CallResult.ANSWER;
            }
            case UNAVAILABLE_TWICE -> calls <= 2 ? CallResult.UNAVAILABLE : decide(SimulatedStatus.APPROVED, null);
            case REFUSE_REQUEST -> {
                decide(SimulatedStatus.FAILED, "UNSUPPORTED_BENEFICIARY_BANK");
                yield CallResult.REFUSED;
            }
            case ALWAYS_UNAVAILABLE -> CallResult.UNAVAILABLE;
            case APPROVED_ANSWER_LOST -> {
                decide(SimulatedStatus.APPROVED, null);
                yield CallResult.ANSWER_LOST;
            }
            case SETTLED_DIFFERENT_AMOUNT, LISTED_TWICE, RETURNED_LATER -> decide(SimulatedStatus.APPROVED, null);
        };
    }

    /**
     * How the payment appears in the daily statement of the day it was received: none
     * while nothing was decided (the provider failed before processing it), once
     * otherwise; scenarios {@code 9008}-{@code 9010} make the statement disagree with what
     * the client was told.
     */
    public List<StatementEntry> statementEntries() {
        if (status == null) {
            return List.of();
        }
        StatementEntry entry = new StatementEntry(paymentId, reference, amount, currency, status.name(),
                reasonCode, createdAt);
        return switch (scenario) {
            case SETTLED_DIFFERENT_AMOUNT -> List.of(entry.withAmount(amount.add(BigDecimal.ONE)));
            case LISTED_TWICE -> List.of(entry, entry);
            case RETURNED_LATER -> List.of(entry.returned("FUNDS_RETURNED_BY_BENEFICIARY_BANK"));
            default -> List.of(entry);
        };
    }

    /** Sets the outcome the first time; a final outcome never changes. */
    private CallResult decide(SimulatedStatus outcome, @Nullable String reason) {
        if (status == null || status == SimulatedStatus.PENDING) {
            status = outcome;
            reasonCode = reason;
        }
        return CallResult.ANSWER;
    }

    /** How the provider answers one call. */
    public enum CallResult {
        /** The payment and its status, at once. */
        ANSWER,
        /** The payment and its status, but after a delay longer than the client waits. */
        LATE_ANSWER,
        /** {@code 503}: the provider is unavailable; nothing was processed. */
        UNAVAILABLE,
        /** {@code 422}: the request is refused; it will never be processed. */
        REFUSED,
        /**
         * {@code 504}: the payment was processed, but the answer is lost on its way back,
         * as when a gateway times out after the provider did its job.
         */
        ANSWER_LOST
    }

    public String getReference() {
        return reference;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public @Nullable SimulatedStatus getStatus() {
        return status;
    }

    public @Nullable String getReasonCode() {
        return reasonCode;
    }

    public int getCalls() {
        return calls;
    }

    public Scenario getScenario() {
        return scenario;
    }
}
