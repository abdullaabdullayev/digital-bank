package com.digitalbank.fx.exception;

/**
 * Error returned to SOAP clients as a fault with a machine-readable {@code <fx:code>} detail.
 * Client faults mean the request was wrong; server faults mean retrying later may help.
 */
public class FxException extends RuntimeException {

    public enum Code { UNKNOWN_CURRENCY, RATES_UNAVAILABLE }

    private final Code code;

    public FxException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }

    public boolean isClientError() {
        return code == Code.UNKNOWN_CURRENCY;
    }
}
