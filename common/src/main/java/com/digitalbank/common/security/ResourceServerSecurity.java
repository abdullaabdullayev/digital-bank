package com.digitalbank.common.security;

import com.digitalbank.common.error.CommonErrorCode;
import com.digitalbank.common.error.ErrorCode;
import com.digitalbank.common.error.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.io.IOException;

/**
 * The security setup every service shares: stateless, JWT bearer tokens from Keycloak validated by
 * the service itself (no trust in the gateway), realm roles mapped to Spring roles, public health
 * and API docs, and 401/403 answered in the common RFC 7807 format.
 * <p>
 * A service applies it and adds its own rules with {@code @PreAuthorize}:
 * <pre>{@code
 * @Bean
 * SecurityFilterChain chain(HttpSecurity http, ObjectMapper om) throws Exception {
 *     return ResourceServerSecurity.apply(http, om).build();
 * }
 * }</pre>
 */
public final class ResourceServerSecurity {

    private ResourceServerSecurity() {
    }

    public static HttpSecurity apply(HttpSecurity http, ObjectMapper objectMapper) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint((request, response, ex) -> writeProblem(response, objectMapper,
                                CommonErrorCode.UNAUTHORIZED, "A valid bearer token is required"))
                        .accessDeniedHandler((request, response, ex) -> writeProblem(response, objectMapper,
                                CommonErrorCode.FORBIDDEN, "You are not allowed to perform this operation")));
    }

    public static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new KeycloakRoleConverter());
        return converter;
    }

    private static void writeProblem(HttpServletResponse response, ObjectMapper objectMapper,
                                     ErrorCode code, String detail) throws IOException {
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), GlobalExceptionHandler.problem(code, detail));
    }
}
