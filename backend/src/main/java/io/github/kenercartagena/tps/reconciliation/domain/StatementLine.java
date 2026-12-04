package io.github.kenercartagena.tps.reconciliation.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.UuidGenerator;
import org.jspecify.annotations.Nullable;

/**
 * One line of the provider's statement, as a run read it: the provider's data, kept as it
 * came, so the run can be checked later. Immutable. Schema: migration {@code V11}.
 */
@Entity
@Table(name = "reconciliation_statement_lines")
@Immutable
public class StatementLine {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false)
    private UUID runId;

    @Column(nullable = false)
    private int lineNumber;

    @Column(nullable = false, length = 64)
    private String providerPaymentId;

    @Column(nullable = false, length = 64)
    private String reference;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(length = 50)
    private @Nullable String reasonCode;

    @Column(nullable = false)
    private Instant receivedAt;

    /** For JPA only. */
    protected StatementLine() {
    }

    /** @param lineNumber its position in the statement, from 1 */
    public StatementLine(UUID runId, int lineNumber, String providerPaymentId, String reference, BigDecimal amount,
            String currency, String status, @Nullable String reasonCode, Instant receivedAt) {
        this.runId = Objects.requireNonNull(runId, "runId");
        if (lineNumber < 1) {
            throw new IllegalArgumentException("Line numbers start at 1");
        }
        this.lineNumber = lineNumber;
        this.providerPaymentId = Objects.requireNonNull(providerPaymentId, "providerPaymentId");
        this.reference = Objects.requireNonNull(reference, "reference");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.currency = Objects.requireNonNull(currency, "currency");
        this.status = Objects.requireNonNull(status, "status");
        this.reasonCode = reasonCode;
        this.receivedAt = Objects.requireNonNull(receivedAt, "receivedAt");
    }

    public UUID getId() {
        return id;
    }

    public UUID getRunId() {
        return runId;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    public String getProviderPaymentId() {
        return providerPaymentId;
    }

    public String getReference() {
        return reference;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getStatus() {
        return status;
    }

    public @Nullable String getReasonCode() {
        return reasonCode;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
