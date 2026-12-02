package com.digitalbank.account.config;

import com.digitalbank.account.iban.IbanGenerator;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(BankProperties.class)
public class AccountConfig {

    @Bean
    IbanGenerator ibanGenerator(BankProperties properties) {
        return new IbanGenerator(properties.code());
    }

    @Bean
    OpenAPI accountServiceOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Account Service API")
                .version("v1")
                .description("Customers, accounts and the double-entry ledger of Digital Bank."));
    }
}
