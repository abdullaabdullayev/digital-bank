package com.digitalbank.transfer.controller;

import com.digitalbank.common.error.BusinessException;
import com.digitalbank.common.error.CommonErrorCode;

import java.util.regex.Pattern;

final class IdempotencyKeys {

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private IdempotencyKeys() {
    }

    static String validate(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        if (!VALID.matcher(key).matches()) {
            throw new BusinessException(CommonErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key must be 8-64 characters: letters, digits, '-' or '_'");
        }
        return key;
    }
}
