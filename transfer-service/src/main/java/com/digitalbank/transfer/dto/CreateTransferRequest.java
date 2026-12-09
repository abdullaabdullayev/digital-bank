package com.digitalbank.transfer.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateTransferRequest(
        @NotNull UUID sourceAccountId,
        @NotNull UUID targetAccountId,
        @Schema(example = "25.00")
        @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal amount,
        @Schema(description = "Currency of the amount and of the source account", example = "AZN")
        @NotNull @Pattern(regexp = "[A-Za-z]{3}", message = "must be a 3-letter ISO 4217 code") String currency,
        @Schema(description = "Currency of the target account; omit for a same-currency transfer. "
                + "When it differs, the amount is converted at the official CBAR rate", example = "USD")
        @Pattern(regexp = "[A-Za-z]{3}", message = "must be a 3-letter ISO 4217 code") String targetCurrency,
        @Schema(example = "Rent for December") @Size(max = 140) String description) {

    public String sourceCurrencyCode() {
        return currency.toUpperCase();
    }

    public String targetCurrencyCode() {
        return targetCurrency == null ? sourceCurrencyCode() : targetCurrency.toUpperCase();
    }
}
