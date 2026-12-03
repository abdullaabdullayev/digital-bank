package com.digitalbank.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end check of the security edge: a real Keycloak (with the same realm file as docker
 * compose) issues tokens, the gateway validates them and forwards the call to a stub downstream
 * service that records what it received.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class GatewayKeycloakIntegrationTest {

    @Container
    static final KeycloakContainer KEYCLOAK = new KeycloakContainer("quay.io/keycloak/keycloak:26.2.5")
            .withRealmImportFile("/digital-bank-realm.json");

    @Container
    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    private static final Map<String, String> lastDownstreamHeaders = new ConcurrentHashMap<>();
    private static final HttpServer DOWNSTREAM = startDownstream();

    @Autowired
    WebTestClient client;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri",
                () -> KEYCLOAK.getAuthServerUrl() + "/realms/digital-bank");
        registry.add("ACCOUNT_SERVICE_URL", () -> "http://localhost:" + DOWNSTREAM.getAddress().getPort());
        registry.add("TRANSFER_SERVICE_URL", () -> "http://localhost:" + DOWNSTREAM.getAddress().getPort());
    }

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
    }

    @BeforeEach
    void reset() {
        lastDownstreamHeaders.clear();
    }

    @Test
    void validTokenIsForwardedToTheService() throws Exception {
        String token = accessToken("alice", "alice");

        client.get().uri("/api/v1/customers/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Request-Id")
                .expectBody(String.class).isEqualTo("downstream-ok");

        assertThat(lastDownstreamHeaders.get("authorization")).isEqualTo("Bearer " + token);
        assertThat(lastDownstreamHeaders.get("x-request-id")).isNotBlank();
    }

    @Test
    void safeClientRequestIdIsKept() throws Exception {
        client.get().uri("/api/v1/accounts/x")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken("teller", "teller"))
                .header("X-Request-Id", "trace-12345678")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Request-Id", "trace-12345678");

        assertThat(lastDownstreamHeaders.get("x-request-id")).isEqualTo("trace-12345678");
    }

    @Test
    void missingTokenIsRejectedWithProblemJson() {
        client.get().uri("/api/v1/accounts/x")
                .header("X-Request-Id", "bad id; <script>")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().value("X-Request-Id", id -> assertThat(id).matches("[0-9a-f-]{36}"))
                .expectBody()
                .jsonPath("$.code").isEqualTo("UNAUTHORIZED")
                .jsonPath("$.status").isEqualTo(401);

        assertThat(lastDownstreamHeaders).isEmpty();
    }

    @Test
    void forgedTokenIsRejected() {
        String forged = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJtYWxsb3J5In0.c2lnbmF0dXJl";

        client.get().uri("/api/v1/accounts/x")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + forged)
                .exchange()
                .expectStatus().isUnauthorized();

        assertThat(lastDownstreamHeaders).isEmpty();
    }

    @Test
    void transferCreationIsRateLimitedPerUser() throws Exception {
        String bob = accessToken("bob", "bob");

        // transfer policy: 10 per minute per user, then 429 until tokens refill
        for (int i = 0; i < 10; i++) {
            client.post().uri("/api/v1/transfers")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob)
                    .exchange()
                    .expectStatus().isOk()
                    .expectHeader().exists("X-RateLimit-Remaining");
        }
        client.post().uri("/api/v1/transfers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bob)
                .exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().valueEquals("Retry-After", "1")
                .expectBody()
                .jsonPath("$.code").isEqualTo("RATE_LIMITED");

        // another user has their own bucket
        client.post().uri("/api/v1/transfers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken("teller", "teller"))
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void healthIsPublic() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();
    }

    private static String accessToken(String username, String password) throws Exception {
        String form = Map.of("grant_type", "password", "client_id", "bank-app",
                        "username", username, "password", password)
                .entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        KEYCLOAK.getAuthServerUrl() + "/realms/digital-bank/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            return new ObjectMapper().readTree(response.body()).get("access_token").asText();
        }
    }

    private static HttpServer startDownstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                exchange.getRequestHeaders().forEach((name, values) ->
                        lastDownstreamHeaders.put(name.toLowerCase(), values.getFirst()));
                byte[] body = "downstream-ok".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
