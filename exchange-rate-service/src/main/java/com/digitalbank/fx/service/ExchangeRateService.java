package com.digitalbank.fx.service;

import com.digitalbank.fx.cbar.CbarClient;
import com.digitalbank.fx.cbar.CbarException;
import com.digitalbank.fx.cbar.CbarProperties;
import com.digitalbank.fx.cbar.RateTable;
import com.digitalbank.fx.exception.FxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/**
 * Exchange rates and conversions based on the official CBAR rates, with AZN as the base: a rate
 * between two foreign currencies is the cross rate through AZN.
 * <p>
 * If the requested day cannot be loaded (CBAR down, holiday without a file), the most recent of
 * the previous {@code bank.cbar.fallback-days} days is used. The response always says which
 * day's rates were applied.
 */
@Service
public class ExchangeRateService {

    public static final String PROVIDER = "CBAR";
    /** Rates are reported with 6 decimals; conversions are computed unrounded and rounded once. */
    static final int RATE_SCALE = 6;
    private static final RoundingMode ROUNDING = RoundingMode.HALF_EVEN;
    private static final Logger log = LoggerFactory.getLogger(ExchangeRateService.class);

    private final CbarClient cbar;
    private final Clock clock;
    private final int fallbackDays;

    public ExchangeRateService(CbarClient cbar, Clock clock, CbarProperties properties) {
        this.cbar = cbar;
        this.clock = clock;
        this.fallbackDays = properties.fallbackDays();
    }

    public record Quote(String source, String target, BigDecimal rate, LocalDate rateDate) {
    }

    public record Conversion(BigDecimal sourceAmount, BigDecimal targetAmount, Quote quote) {
    }

    public Quote rate(String source, String target, LocalDate date) {
        RateTable table = table(date);
        return new Quote(source, target,
                crossRate(table, source, target).setScale(RATE_SCALE, ROUNDING), table.date());
    }

    /** Converts with the latest rates; the target amount is rounded half-even to 2 decimals. */
    public Conversion convert(String source, String target, BigDecimal amount) {
        RateTable table = table(null);
        BigDecimal rate = crossRate(table, source, target);
        BigDecimal converted = amount.multiply(rate, MathContext.DECIMAL64).setScale(2, ROUNDING);
        return new Conversion(amount, converted,
                new Quote(source, target, rate.setScale(RATE_SCALE, ROUNDING), table.date()));
    }

    /** All rates of the day against AZN, sorted by currency code. */
    public List<Quote> list(LocalDate date) {
        RateTable table = table(date);
        return table.aznPerUnit().entrySet().stream()
                .map(e -> new Quote(e.getKey(), RateTable.BASE, e.getValue().setScale(RATE_SCALE, ROUNDING),
                        table.date()))
                .sorted(Comparator.comparing(Quote::source))
                .toList();
    }

    private RateTable table(LocalDate requested) {
        LocalDate day = requested != null ? requested : LocalDate.now(clock);
        for (int back = 0; back <= fallbackDays; back++) {
            try {
                return cbar.ratesFor(day.minusDays(back));
            } catch (CbarException ex) {
                log.warn("No CBAR rates for {}: {}", day.minusDays(back), ex.getMessage());
            }
        }
        throw new FxException(FxException.Code.RATES_UNAVAILABLE,
                "No official rates available for " + day + " or the " + fallbackDays + " days before");
    }

    private static BigDecimal crossRate(RateTable table, String source, String target) {
        BigDecimal sourceInAzn = known(table, source);
        BigDecimal targetInAzn = known(table, target);
        return sourceInAzn.divide(targetInAzn, MathContext.DECIMAL64);
    }

    private static BigDecimal known(RateTable table, String currency) {
        return table.aznPerUnit(currency).orElseThrow(() -> new FxException(FxException.Code.UNKNOWN_CURRENCY,
                "CBAR publishes no rate for " + currency));
    }
}
