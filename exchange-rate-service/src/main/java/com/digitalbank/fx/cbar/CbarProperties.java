package com.digitalbank.fx.cbar;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("bank.cbar")
public record CbarProperties(String baseUrl, Duration connectTimeout, Duration readTimeout, int fallbackDays) {
}
