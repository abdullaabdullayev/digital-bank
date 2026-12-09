package com.digitalbank.transfer.dto;

import com.digitalbank.transfer.model.Transfer;
import com.digitalbank.transfer.model.TransferStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TransferResponse(UUID id, UUID sourceAccountId, UUID targetAccountId, BigDecimal amount,
                               String currency, BigDecimal creditAmount, String creditCurrency,
                               BigDecimal exchangeRate, String description, TransferStatus status,
                               String failureReason, Instant createdAt, Instant updatedAt) {

    public static TransferResponse from(Transfer t) {
        return new TransferResponse(t.getId(), t.getSourceAccountId(), t.getTargetAccountId(), t.getAmount(),
                t.getCurrency(), t.getCreditAmount(), t.getCreditCurrency(), t.getExchangeRate(), t.getDescription(), t.getStatus(), t.getFailureReason(),
                t.getCreatedAt(), t.getUpdatedAt());
    }
}
