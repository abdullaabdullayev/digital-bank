package com.digitalbank.account.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Deposit or withdrawal in the account's own currency. */
public record MoneyOperationRequest(
        @Schema(example = "150.00")
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 17, fraction = 2) BigDecimal amount,
        @Schema(example = "Cash deposit at branch")
        @Size(max = 140) String description) {
}
