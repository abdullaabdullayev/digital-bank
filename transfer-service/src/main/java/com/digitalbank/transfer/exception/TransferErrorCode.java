package com.digitalbank.transfer.exception;

import com.digitalbank.common.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum TransferErrorCode implements ErrorCode {

    TRANSFER_NOT_FOUND(HttpStatus.NOT_FOUND, "Transfer not found"),
    SAME_ACCOUNT(HttpStatus.BAD_REQUEST, "Source and target account are the same"),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY, "Idempotency key was used for a different request"),
    REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "A request with this idempotency key is in progress");

    private final HttpStatus status;
    private final String title;

    TransferErrorCode(HttpStatus status, String title) {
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
