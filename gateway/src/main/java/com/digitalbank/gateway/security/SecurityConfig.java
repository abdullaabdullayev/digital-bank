package com.digitalbank.gateway.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;

/**
 * The gateway is the first line of defence: every API call needs a valid Keycloak access token
 * (signature checked against the realm's JWKS, issuer and expiry validated). The token is passed on
 * unchanged, and each service validates it again and applies its own role rules.
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    @Bean
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(auth -> auth
                        .pathMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> { })
                        .authenticationEntryPoint((exchange, ex) -> ProblemResponses.write(exchange,
                                HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required",
                                "A valid bearer token is required"))
                        .accessDeniedHandler((exchange, ex) -> ProblemResponses.write(exchange,
                                HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied",
                                "You are not allowed to perform this operation")))
                .build();
    }
}
