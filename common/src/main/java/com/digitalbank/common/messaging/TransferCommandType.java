package com.digitalbank.common.messaging;

public enum TransferCommandType {
    /** Take money from the source account into the bank's transit account. */
    DEBIT,
    /** Move money from the transit account into the target account. */
    CREDIT,
    /** Compensation: give the debited money back to the source account. */
    REFUND
}
