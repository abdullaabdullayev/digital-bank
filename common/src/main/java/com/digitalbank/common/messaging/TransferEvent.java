package com.digitalbank.common.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * Outcome of a {@link TransferCommand}, published by account-service.
 *
 * @param reasonCode error code when {@code succeeded} is false, e.g. {@code INSUFFICIENT_FUNDS}
 */
public record TransferEvent(
        UUID messageId,
        UUID transferId,
        UUID commandId,
        TransferCommandType commandType,
        boolean succeeded,
        String reasonCode,
        Instant createdAt) {

    public static TransferEvent succeeded(TransferCommand command) {
        return new TransferEvent(UUID.randomUUID(), command.transferId(), command.messageId(),
                command.type(), true, null, Instant.now());
    }

    public static TransferEvent rejected(TransferCommand command, String reasonCode) {
        return new TransferEvent(UUID.randomUUID(), command.transferId(), command.messageId(),
                command.type(), false, reasonCode, Instant.now());
    }
}
