package com.digitalbank.account.model;

/**
 * {@code CUSTOMER} accounts belong to customers and may never go below zero.
 * {@code INTERNAL} accounts are the bank's own ledger accounts (for example the cash account that
 * is the counterpart of every deposit and withdrawal); their balance may be negative.
 */
public enum AccountType {
    CUSTOMER,
    INTERNAL
}
