package com.digitalbank.fx.cbar;

/** The rates of a day could not be loaded from CBAR (network error, missing day, malformed file). */
public class CbarException extends RuntimeException {

    public CbarException(String message) {
        super(message);
    }

    public CbarException(String message, Throwable cause) {
        super(message, cause);
    }
}
