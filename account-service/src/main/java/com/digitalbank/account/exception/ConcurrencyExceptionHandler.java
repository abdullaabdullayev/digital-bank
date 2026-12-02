package com.digitalbank.account.exception;

import com.digitalbank.common.error.BusinessException;
import com.digitalbank.common.error.GlobalExceptionHandler;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns an optimistic-locking conflict into a 409 with a stable code, so the client knows the
 * request is safe to retry. Without this the shared handler would report it as an internal error.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ConcurrencyExceptionHandler {

    private final GlobalExceptionHandler delegate;

    public ConcurrencyExceptionHandler(GlobalExceptionHandler delegate) {
        this.delegate = delegate;
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ProblemDetail handleConflict(OptimisticLockingFailureException ex) {
        return delegate.handleBusiness(new BusinessException(AccountErrorCode.CONCURRENT_UPDATE,
                "The account was changed by another request; retry the operation"));
    }
}
