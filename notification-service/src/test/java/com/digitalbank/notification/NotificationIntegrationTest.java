package com.digitalbank.notification;

import com.digitalbank.common.messaging.Topics;
import com.digitalbank.common.messaging.TransferLifecycleEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Kafka -> inbox -> REST API, against real Kafka and PostgreSQL. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class NotificationIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    ConsumerFactory<String, String> consumerFactory;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void finishedTransferLandsInTheInitiatorsInbox() throws Exception {
        String user = "user-" + UUID.randomUUID();
        TransferLifecycleEvent completed = event(user, "COMPLETED", null);

        // delivered twice, as at-least-once delivery allows: still one notification
        publish(completed);
        publish(completed);
        publish(event(user, "FAILED", "INSUFFICIENT_FUNDS"));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                mvc.perform(get("/api/v1/notifications/unread-count").with(customer(user)))
                        .andExpect(jsonPath("$.unread").value(2)));
        Integer stored = jdbc.queryForObject("select count(*) from notifications where transfer_id = ?",
                Integer.class, completed.transferId());
        assertThat(stored).isEqualTo(1);

        mvc.perform(get("/api/v1/notifications").with(customer(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[?(@.type == 'TRANSFER_COMPLETED')].message")
                        .value("Your transfer of 25.00 AZN was completed."))
                .andExpect(jsonPath("$.content[?(@.type == 'TRANSFER_FAILED')].read").value(false));
    }

    @Test
    void markingAsReadAndPrivacy() throws Exception {
        String owner = "owner-" + UUID.randomUUID();
        publish(event(owner, "COMPENSATED", "ACCOUNT_NOT_ACTIVE"));
        publish(event(owner, "COMPLETED", null));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                mvc.perform(get("/api/v1/notifications/unread-count").with(customer(owner)))
                        .andExpect(jsonPath("$.unread").value(2)));
        String id = json.readTree(mvc.perform(get("/api/v1/notifications").with(customer(owner)))
                .andReturn().getResponse().getContentAsString()).get("content").get(0).get("id").asText();

        // another customer sees nothing and cannot touch it: 404, not 403, so ids cannot be probed
        mvc.perform(get("/api/v1/notifications").with(customer("intruder")))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(post("/api/v1/notifications/" + id + "/read").with(customer("intruder")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"));

        mvc.perform(post("/api/v1/notifications/" + id + "/read").with(customer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true));
        mvc.perform(get("/api/v1/notifications").param("unreadOnly", "true").with(customer(owner)))
                .andExpect(jsonPath("$.totalElements").value(1));

        mvc.perform(post("/api/v1/notifications/read-all").with(customer(owner))).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/notifications/unread-count").with(customer(owner)))
                .andExpect(jsonPath("$.unread").value(0));

        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
    }

    @Test
    void malformedEventGoesToDeadLetterTopic() throws Exception {
        String poison = "not-json-" + UUID.randomUUID();
        kafka.send(Topics.TRANSFER_LIFECYCLE, "poison", poison).get();

        try (Consumer<String, String> dlt = consumerFactory.createConsumer("dlt-" + UUID.randomUUID(), null)) {
            dlt.subscribe(List.of(Topics.TRANSFER_LIFECYCLE + Topics.DLT_SUFFIX));
            List<String> values = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                dlt.poll(Duration.ofMillis(500)).forEach(r -> values.add(r.value()));
                return values.contains(poison);
            });
        }
    }

    private void publish(TransferLifecycleEvent event) throws Exception {
        kafka.send(Topics.TRANSFER_LIFECYCLE, event.transferId().toString(), json.writeValueAsString(event)).get();
    }

    private static TransferLifecycleEvent event(String initiator, String status, String reason) {
        return TransferLifecycleEvent.of(UUID.randomUUID(), status, initiator, UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("25.00"), "AZN", new BigDecimal("25.00"), "AZN", reason);
    }

    private static RequestPostProcessor customer(String subject) {
        return jwt().jwt(j -> j.subject(subject)).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
