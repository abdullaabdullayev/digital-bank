package com.digitalbank.account.dto;

import com.digitalbank.account.model.EntryDirection;
import com.digitalbank.account.model.LedgerEntry;
import com.digitalbank.account.model.PostingType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LedgerEntryResponse(UUID id, UUID postingId, PostingType type, EntryDirection direction,
                                  BigDecimal amount, String currency, BigDecimal balanceAfter,
                                  String description, Instant createdAt) {

    public static LedgerEntryResponse from(LedgerEntry e) {
        return new LedgerEntryResponse(e.getId(), e.getPosting().getId(), e.getPosting().getType(),
                e.getDirection(), e.getAmount().amount(), e.getAmount().currency().getCurrencyCode(),
                e.getBalanceAfter().amount(), e.getPosting().getDescription(), e.getCreatedAt());
    }
}
