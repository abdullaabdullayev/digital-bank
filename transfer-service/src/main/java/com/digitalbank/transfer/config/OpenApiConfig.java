package com.digitalbank.transfer.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    private static final String BEARER = "keycloak-token";

    @Bean
    OpenAPI transferServiceOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Transfer Service API")
                        .version("v1")
                        .description("Money transfers between accounts, executed as a Kafka saga."))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Access token from Keycloak realm digital-bank")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
