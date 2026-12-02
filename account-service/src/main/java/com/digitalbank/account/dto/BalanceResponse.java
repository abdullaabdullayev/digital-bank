package com.digitalbank.account.dto;

import com.digitalbank.account.model.Account;

import java.math.BigDecimal;

public record BalanceResponse(String iban, BigDecimal balance, String currency) {

    public static BalanceResponse from(Account a) {
        return new BalanceResponse(a.getNumber(), a.getBalance().amount(), a.getCurrency().getCurrencyCode());
    }
}
