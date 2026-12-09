package com.digitalbank.fx.cbar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

/**
 * Official rates of one day: how many AZN one unit of each currency costs.
 * CBAR quotes some currencies per 100 units; those are already divided here.
 */
public record RateTable(LocalDate date, Map<String, BigDecimal> aznPerUnit) {

    public static final String BASE = "AZN";

    public RateTable {
        aznPerUnit = Map.copyOf(aznPerUnit);
    }

    public Optional<BigDecimal> aznPerUnit(String currency) {
        return BASE.equals(currency) ? Optional.of(BigDecimal.ONE) : Optional.ofNullable(aznPerUnit.get(currency));
    }
}
