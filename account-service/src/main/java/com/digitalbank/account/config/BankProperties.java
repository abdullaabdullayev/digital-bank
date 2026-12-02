package com.digitalbank.account.config;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Currency;
import java.util.Set;

/**
 * @param code                4-letter bank identifier used inside IBANs
 * @param supportedCurrencies currencies in which accounts can be opened
 */
@Validated
@ConfigurationProperties(prefix = "bank")
public record BankProperties(
        @Pattern(regexp = "[A-Z]{4}") String code,
        @NotEmpty Set<Currency> supportedCurrencies) {
}
