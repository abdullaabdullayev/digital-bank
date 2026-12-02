package com.digitalbank.transfer.model;

import java.util.UUID;

/** An event arrived that does not fit the transfer's current state (late or out-of-order message). */
public class IllegalTransitionException extends RuntimeException {

    public IllegalTransitionException(UUID transferId, TransferStatus actual, TransferStatus expected) {
        super("Transfer " + transferId + " is " + actual + ", expected " + expected);
    }
}
