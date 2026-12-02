package com.digitalbank.common.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A step of a transfer saga that account-service must execute.
 *
 * @param messageId     unique per message; consumers use it to ignore redelivered duplicates
 * @param requiredOwner for {@code DEBIT} only: the login that must own the account, or {@code null}
 *                      when a bank employee initiated the transfer
 */
public record TransferCommand(
        UUID messageId,
        UUID transferId,
        TransferCommandType type,
        UUID accountId,
        BigDecimal amount,
        String currency,
        String requiredOwner,
        Instant createdAt) {

    public static TransferCommand of(UUID transferId, TransferCommandType type, UUID accountId,
                                     BigDecimal amount, String currency, String requiredOwner) {
        return new TransferCommand(UUID.randomUUID(), transferId, type, accountId, amount, currency,
                requiredOwner, Instant.now());
    }
}
