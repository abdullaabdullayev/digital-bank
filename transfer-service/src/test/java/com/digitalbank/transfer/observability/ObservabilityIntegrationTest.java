package com.digitalbank.transfer.observability;

import com.digitalbank.common.messaging.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tracing and metrics switched on (they are off in other tests): the trace of an HTTP request
 * must survive the outbox and reach Kafka, and business metrics must be scrapeable.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@Testcontainers(disabledWithoutDocker = true)
class ObservabilityIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");

    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        KAFKA.start();
        REDIS.start();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ConsumerFactory<String, String> consumerFactory;

    @Test
    void traceOfTheRequestContinuesThroughTheOutboxIntoKafka() throws Exception {
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String id = startTransfer("00-" + traceId + "-00f067aa0ba902b7-01");

        String stored = jdbc.queryForObject("select trace_parent from outbox_messages where payload like ?",
                String.class, "%" + id + "%");
        assertThat(stored).as("traceparent stored with the message").contains(traceId);

        AtomicReference<ConsumerRecord<String, String>> debit = new AtomicReference<>();
        try (Consumer<String, String> consumer = consumerFactory.createConsumer("trace-" + UUID.randomUUID(), null)) {
            consumer.subscribe(List.of(Topics.TRANSFER_COMMANDS));
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (r.value().contains(id)) {
                        debit.set(r);
                    }
                });
                return debit.get() != null;
            });
        }
        Header header = debit.get().headers().lastHeader("traceparent");
        assertThat(header).as("Kafka record carries the trace context").isNotNull();
        assertThat(new String(header.value(), StandardCharsets.UTF_8))
                .as("same trace as the HTTP request").contains(traceId);
    }

    @Test
    void businessMetricsAreExposedForPrometheus() throws Exception {
        startTransfer(null);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            String metrics = mvc.perform(get("/actuator/prometheus"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(metrics)
                    .contains("bank_transfers_started_total{")
                    .contains("bank_outbox_pending{")
                    .contains("application=\"transfer-service\"")
                    .contains("http_server_requests_seconds_bucket{");
        });
    }

    private String startTransfer(String traceparent) throws Exception {
        var request = post("/api/v1/transfers")
                .with(jwt().jwt(j -> j.subject("tracer")).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sourceAccountId": "%s", "targetAccountId": "%s", "amount": 5.00, "currency": "AZN"}
                        """.formatted(UUID.randomUUID(), UUID.randomUUID()));
        if (traceparent != null) {
            request.header("traceparent", traceparent);
        }
        String response = mvc.perform(request).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asText();
    }
}
