package com.digitalbank.common.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Published once per transfer when its saga ends.
 *
 * @param status        COMPLETED, FAILED, COMPENSATED or COMPENSATION_FAILED
 * @param initiatedBy   Keycloak user id of whoever started the transfer
 * @param failureReason reason code of the rejected step, {@code null} when completed
 */
public record TransferLifecycleEvent(
        UUID messageId,
        UUID transferId,
        String status,
        String initiatedBy,
        UUID sourceAccountId,
        UUID targetAccountId,
        BigDecimal amount,
        String currency,
        BigDecimal creditAmount,
        String creditCurrency,
        String failureReason,
        Instant occurredAt) {

    public static TransferLifecycleEvent of(UUID transferId, String status, String initiatedBy, UUID sourceAccountId,
                                            UUID targetAccountId, BigDecimal amount, String currency,
                                            BigDecimal creditAmount, String creditCurrency, String failureReason) {
        return new TransferLifecycleEvent(UUID.randomUUID(), transferId, status, initiatedBy, sourceAccountId,
                targetAccountId, amount, currency, creditAmount, creditCurrency, failureReason, Instant.now());
    }
}
