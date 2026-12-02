package com.digitalbank.transfer.model;

/**
 * States of the transfer saga.
 * <pre>
 * PENDING --debit ok--> DEBITED --credit ok--> COMPLETED
 *    |                     |
 * debit rejected      credit rejected
 *    v                     v
 *  FAILED            COMPENSATING --refund ok--> COMPENSATED
 *                          |
 *                    refund rejected --> COMPENSATION_FAILED (needs manual action)
 * </pre>
 */
public enum TransferStatus {
    PENDING,
    DEBITED,
    COMPLETED,
    FAILED,
    COMPENSATING,
    COMPENSATED,
    COMPENSATION_FAILED;

    public boolean isFinal() {
        return this == COMPLETED || this == FAILED || this == COMPENSATED || this == COMPENSATION_FAILED;
    }
}
