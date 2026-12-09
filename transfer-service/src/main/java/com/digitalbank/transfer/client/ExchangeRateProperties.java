package com.digitalbank.transfer.client;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("bank.exchange-rate")
public record ExchangeRateProperties(String url, Duration connectTimeout, Duration readTimeout) {
}
