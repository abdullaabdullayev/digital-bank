package com.digitalbank.account.exception;

import com.digitalbank.common.error.CommonErrorCode;
import com.digitalbank.common.error.GlobalExceptionHandler;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Service-specific exceptions that the shared handler would otherwise report as internal errors.
 * Ordered first so these handlers win over the catch-all in {@link GlobalExceptionHandler}.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AccountExceptionHandler {

    /** Optimistic-locking conflict: tells the client the request is safe to retry. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ProblemDetail handleConflict(OptimisticLockingFailureException ex) {
        return GlobalExceptionHandler.problem(AccountErrorCode.CONCURRENT_UPDATE,
                "The account was changed by another request; retry the operation");
    }

    /** Raised by {@code @PreAuthorize} when the caller lacks the role or does not own the resource. */
    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleAccessDenied(AccessDeniedException ex) {
        return GlobalExceptionHandler.problem(CommonErrorCode.FORBIDDEN,
                "You are not allowed to perform this operation");
    }
}
