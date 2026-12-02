package com.digitalbank.account.exception;

import com.digitalbank.common.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum AccountErrorCode implements ErrorCode {

    CUSTOMER_NOT_FOUND(HttpStatus.NOT_FOUND, "Customer not found"),
    CUSTOMER_ALREADY_EXISTS(HttpStatus.CONFLICT, "Customer already exists"),
    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "Account not found"),
    ACCOUNT_NOT_ACTIVE(HttpStatus.CONFLICT, "Account is not active"),
    UNSUPPORTED_CURRENCY(HttpStatus.BAD_REQUEST, "Currency is not supported"),
    CURRENCY_MISMATCH(HttpStatus.BAD_REQUEST, "Currency does not match the account"),
    INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_ENTITY, "Insufficient funds"),
    NON_ZERO_BALANCE(HttpStatus.CONFLICT, "Account balance is not zero"),
    NOT_ACCOUNT_OWNER(HttpStatus.FORBIDDEN, "Account belongs to another customer"),
    CONCURRENT_UPDATE(HttpStatus.CONFLICT, "Account was modified concurrently");

    private final HttpStatus status;
    private final String title;

    AccountErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String title() {
        return title;
    }
}
