package com.digitalbank.account.model;

/**
 * Side of a ledger entry. Balances are kept from the bank's liability point of view:
 * a {@code CREDIT} increases an account balance, a {@code DEBIT} decreases it.
 */
public enum EntryDirection {
    DEBIT,
    CREDIT
}
