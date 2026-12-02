package com.digitalbank.account.dto;

import com.digitalbank.account.model.Account;
import com.digitalbank.account.model.AccountStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AccountResponse(UUID id, String iban, UUID customerId, String currency, BigDecimal balance,
                              AccountStatus status, Instant openedAt, Instant closedAt) {

    public static AccountResponse from(Account a) {
        return new AccountResponse(a.getId(), a.getNumber(), a.getCustomer().getId(),
                a.getCurrency().getCurrencyCode(), a.getBalance().amount(), a.getStatus(),
                a.getOpenedAt(), a.getClosedAt());
    }
}
