package com.digitalbank.account.config;

import com.digitalbank.account.iban.IbanGenerator;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(BankProperties.class)
public class AccountConfig {

    private static final String BEARER = "keycloak-token";

    @Bean
    IbanGenerator ibanGenerator(BankProperties properties) {
        return new IbanGenerator(properties.code());
    }

    /** Swagger UI shows an "Authorize" button where a Keycloak access token can be pasted. */
    @Bean
    OpenAPI accountServiceOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Account Service API")
                        .version("v1")
                        .description("Customers, accounts and the double-entry ledger of Digital Bank."))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Access token from Keycloak realm digital-bank")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
