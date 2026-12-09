package com.digitalbank.transfer.model;

import com.digitalbank.common.messaging.TransferCommand;
import com.digitalbank.common.messaging.TransferCommandType;
import com.digitalbank.common.messaging.TransferEvent;
import com.digitalbank.common.messaging.TransferLifecycleEvent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A money transfer and the state of its saga (orchestration style: this service decides every
 * next step, account-service only executes commands).
 * <p>
 * {@link #start()} produces the first command; {@link #apply(TransferEvent)} moves the state
 * machine for each outcome and returns the next command, if any. The entity holds no Kafka or
 * database code, so the whole flow is unit-testable.
 */
@Entity
@Table(name = "transfers")
public class Transfer {

    @Id
    private UUID id;

    @Column(name = "source_account_id", nullable = false)
    private UUID sourceAccountId;

    @Column(name = "target_account_id", nullable = false)
    private UUID targetAccountId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    /** What the target account receives; equals amount and currency for a same-currency transfer. */
    @Column(name = "credit_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal creditAmount;

    @Column(name = "credit_currency", nullable = false, length = 3)
    private String creditCurrency;

    /** 1 unit of {@code currency} in {@code creditCurrency}, fixed when the transfer is created; null if no conversion. */
    @Column(name = "exchange_rate", precision = 19, scale = 6)
    private BigDecimal exchangeRate;

    @Column(length = 140)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private TransferStatus status;

    @Column(name = "failure_reason", length = 64)
    private String failureReason;

    /** Keycloak user id of whoever created the transfer. */
    @Column(name = "initiated_by", nullable = false, length = 64)
    private String initiatedBy;

    /** Client-supplied {@code Idempotency-Key}; unique per initiator, so a retried request is not duplicated. */
    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Transfer() {
        // for JPA
    }

    /** Same-currency transfer. */
    public Transfer(UUID sourceAccountId, UUID targetAccountId, BigDecimal amount, String currency,
                    String description, String initiatedBy, String idempotencyKey) {
        this(sourceAccountId, targetAccountId, amount, currency, amount, currency, null,
                description, initiatedBy, idempotencyKey);
    }

    /**
     * Transfer that may convert: the source is debited {@code amount} in {@code currency}, the
     * target is credited {@code creditAmount} in {@code creditCurrency}. The rate is fixed here,
     * so a later rate change cannot alter a running saga or its refund.
     */
    public Transfer(UUID sourceAccountId, UUID targetAccountId, BigDecimal amount, String currency,
                    BigDecimal creditAmount, String creditCurrency, BigDecimal exchangeRate,
                    String description, String initiatedBy, String idempotencyKey) {
        if (Objects.equals(sourceAccountId, targetAccountId)) {
            throw new IllegalArgumentException("Source and target account must differ");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        this.id = UUID.randomUUID();
        this.sourceAccountId = Objects.requireNonNull(sourceAccountId);
        this.targetAccountId = Objects.requireNonNull(targetAccountId);
        this.amount = amount;
        this.currency = currency.toUpperCase();
        if (creditAmount == null || creditAmount.signum() <= 0) {
            throw new IllegalArgumentException("Credit amount must be positive");
        }
        this.creditAmount = creditAmount;
        this.creditCurrency = creditCurrency.toUpperCase();
        if (!this.currency.equals(this.creditCurrency) && exchangeRate == null) {
            throw new IllegalArgumentException("A conversion needs an exchange rate");
        }
        this.exchangeRate = exchangeRate;
        this.description = description;
        this.initiatedBy = Objects.requireNonNull(initiatedBy);
        this.idempotencyKey = idempotencyKey;
        this.status = TransferStatus.PENDING;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    /**
     * First saga step: debit the source account.
     *
     * @param requiredOwner login that must own the source account; {@code null} for bank staff
     */
    public TransferCommand start(String requiredOwner) {
        requireStatus(TransferStatus.PENDING);
        return command(TransferCommandType.DEBIT, sourceAccountId, requiredOwner);
    }

    /** Advances the saga with the outcome of a command; returns the next command, if there is one. */
    public Optional<TransferCommand> apply(TransferEvent event) {
        if (!id.equals(event.transferId())) {
            throw new IllegalArgumentException("Event belongs to transfer " + event.transferId());
        }
        TransferCommand next = switch (event.commandType()) {
            case DEBIT -> {
                requireStatus(TransferStatus.PENDING);
                if (event.succeeded()) {
                    moveTo(TransferStatus.DEBITED);
                    yield TransferCommand.of(id, TransferCommandType.CREDIT, targetAccountId, creditAmount,
                            creditCurrency, null);
                }
                fail(TransferStatus.FAILED, event.reasonCode());
                yield null;
            }
            case CREDIT -> {
                requireStatus(TransferStatus.DEBITED);
                if (event.succeeded()) {
                    moveTo(TransferStatus.COMPLETED);
                    yield null;
                }
                // the money already left the source account: give it back
                fail(TransferStatus.COMPENSATING, event.reasonCode());
                yield command(TransferCommandType.REFUND, sourceAccountId, null);
            }
            case REFUND -> {
                requireStatus(TransferStatus.COMPENSATING);
                if (event.succeeded()) {
                    moveTo(TransferStatus.COMPENSATED);
                } else {
                    moveTo(TransferStatus.COMPENSATION_FAILED);
                }
                yield null;
            }
        };
        return Optional.ofNullable(next);
    }

    /** The final outcome, for services outside the saga; only valid once the saga has ended. */
    public TransferLifecycleEvent outcome() {
        if (!status.isFinal()) {
            throw new IllegalStateException("Transfer " + id + " is still " + status);
        }
        return TransferLifecycleEvent.of(id, status.name(), initiatedBy, sourceAccountId, targetAccountId,
                amount, currency, creditAmount, creditCurrency, failureReason);
    }

    /** Debit and refund move the source amount in the source currency. */
    private TransferCommand command(TransferCommandType type, UUID accountId, String requiredOwner) {
        return TransferCommand.of(id, type, accountId, amount, currency, requiredOwner);
    }

    private void fail(TransferStatus newStatus, String reason) {
        this.failureReason = reason;
        moveTo(newStatus);
    }

    private void moveTo(TransferStatus newStatus) {
        this.status = newStatus;
        this.updatedAt = Instant.now();
    }

    private void requireStatus(TransferStatus expected) {
        if (status != expected) {
            throw new IllegalTransitionException(id, status, expected);
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getSourceAccountId() {
        return sourceAccountId;
    }

    public UUID getTargetAccountId() {
        return targetAccountId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getCreditAmount() {
        return creditAmount;
    }

    public String getCreditCurrency() {
        return creditCurrency;
    }

    public BigDecimal getExchangeRate() {
        return exchangeRate;
    }

    public boolean isCrossCurrency() {
        return !currency.equals(creditCurrency);
    }

    public String getDescription() {
        return description;
    }

    public TransferStatus getStatus() {
        return status;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public String getInitiatedBy() {
        return initiatedBy;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
