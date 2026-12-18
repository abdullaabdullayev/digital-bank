package com.digitalbank.fx.cbar;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;

/**
 * Downloads the official rates of a day from CBAR. Each day's table is cached in Redis
 * (see {@code CacheConfig}): rates of a past day never change, so CBAR is called at most once
 * per day and service instance group.
 */
@Component
public class CbarClient {

    public static final String CACHE = "cbar-rates";

    private final RestClient http;
    private final MeterRegistry meters;

    public CbarClient(RestClient.Builder builder, CbarProperties properties, MeterRegistry meters) {
        this.meters = meters;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        this.http = builder
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    @Cacheable(cacheNames = CACHE, key = "#date.toString()")
    public RateTable ratesFor(LocalDate date) {
        RateTable table;
        try {
            table = fetch(date);
        } catch (CbarException ex) {
            count("failure");
            throw ex;
        }
        count("success");
        return table;
    }

    /** {@code bank.cbar.requests} by {@code outcome}: a rising failure rate means CBAR is unreachable. */
    private void count(String outcome) {
        meters.counter("bank.cbar.requests", "outcome", outcome).increment();
    }

    private RateTable fetch(LocalDate date) {
        byte[] body;
        try {
            body = http.get().uri("/{day}.xml", CbarXmlParser.DATE.format(date))
                    .retrieve()
                    .body(byte[].class);
        } catch (RestClientException ex) {
            throw new CbarException("CBAR rates for " + date + " are not available: " + ex.getMessage(), ex);
        }
        if (body == null || body.length == 0) {
            throw new CbarException("CBAR returned an empty file for " + date);
        }
        return CbarXmlParser.parse(new ByteArrayInputStream(body));
    }
}
