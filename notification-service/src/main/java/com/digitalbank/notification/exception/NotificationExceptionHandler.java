package com.digitalbank.notification.exception;

import com.digitalbank.common.error.CommonErrorCode;
import com.digitalbank.common.error.GlobalExceptionHandler;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Ordered before the shared catch-all so {@code @PreAuthorize} denials become 403, not 500. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class NotificationExceptionHandler {

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleAccessDenied(AccessDeniedException ex) {
        return GlobalExceptionHandler.problem(CommonErrorCode.FORBIDDEN,
                "You are not allowed to perform this operation");
    }
}
