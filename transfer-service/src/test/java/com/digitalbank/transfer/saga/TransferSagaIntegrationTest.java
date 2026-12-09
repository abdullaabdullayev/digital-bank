package com.digitalbank.transfer.saga;

import com.digitalbank.common.messaging.Topics;
import com.digitalbank.common.messaging.TransferCommand;
import com.digitalbank.common.messaging.TransferCommandType;
import com.digitalbank.common.messaging.TransferEvent;
import com.digitalbank.common.messaging.TransferLifecycleEvent;
import com.digitalbank.common.error.BusinessException;
import com.digitalbank.transfer.client.ExchangeRateClient;
import com.digitalbank.transfer.exception.TransferErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The saga orchestrator against real Kafka, PostgreSQL and Redis. account-service is replaced by a small
 * fake participant that answers every command, can be told to reject some, and delivers every
 * answer twice to prove the orchestrator is idempotent.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@Import(TransferSagaIntegrationTest.FakeAccountService.class)
class TransferSagaIntegrationTest {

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
    KafkaTemplate<String, String> kafka;

    @Autowired
    ConsumerFactory<String, String> consumerFactory;

    @Autowired
    StringRedisTemplate redis;

    @MockitoBean
    ExchangeRateClient exchangeRates;

    @Test
    void successfulTransferCompletes() throws Exception {
        UUID source = UUID.randomUUID();
        UUID target = UUID.randomUUID();

        String id = startTransfer(customer("alice"), source, target, null);

        awaitStatus(id, "COMPLETED");
        assertThat(commandsFor(id)).extracting(TransferCommand::type)
                .containsExactly(TransferCommandType.DEBIT, TransferCommandType.CREDIT);
        assertThat(commandsFor(id).getFirst().requiredOwner()).isEqualTo("alice");
        assertThat(commandsFor(id).getFirst().accountId()).isEqualTo(source);
        assertThat(commandsFor(id).get(1).accountId()).isEqualTo(target);

        TransferLifecycleEvent outcome = lifecycleEventOf(id);
        assertThat(outcome.status()).isEqualTo("COMPLETED");
        assertThat(outcome.initiatedBy()).isEqualTo("alice");
        assertThat(outcome.amount()).isEqualByComparingTo("25.00");
    }

    @Test
    void sameCurrencyTransferDoesNotCallTheRateService() throws Exception {
        String id = startTransfer(customer("frank"), UUID.randomUUID(), UUID.randomUUID(), null);

        mvc.perform(get("/api/v1/transfers/" + id).with(customer("frank")))
                .andExpect(jsonPath("$.creditAmount").value(25.00))
                .andExpect(jsonPath("$.creditCurrency").value("AZN"))
                .andExpect(jsonPath("$.exchangeRate").doesNotExist());
        verifyNoInteractions(exchangeRates);
    }

    @Test
    void crossCurrencyTransferCreditsTheConvertedAmount() throws Exception {
        UUID source = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        when(exchangeRates.convert("USD", "AZN", new BigDecimal("100.00")))
                .thenReturn(new ExchangeRateClient.Conversion(new BigDecimal("170.00"), new BigDecimal("1.700000"),
                        LocalDate.of(2026, 12, 9)));

        String response = mvc.perform(post("/api/v1/transfers").with(customer("grace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId": "%s", "targetAccountId": "%s", "amount": 100.00,
                                 "currency": "usd", "targetCurrency": "AZN"}
                                """.formatted(source, target)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.creditAmount").value(170.00))
                .andExpect(jsonPath("$.creditCurrency").value("AZN"))
                .andExpect(jsonPath("$.exchangeRate").value(1.7))
                .andReturn().getResponse().getContentAsString();
        String id = json.readTree(response).get("id").asText();

        awaitStatus(id, "COMPLETED");
        List<TransferCommand> commands = commandsFor(id);
        assertThat(commands.get(0).amount()).isEqualByComparingTo("100.00");
        assertThat(commands.get(0).currency()).isEqualTo("USD");
        assertThat(commands.get(1).amount()).isEqualByComparingTo("170.00");
        assertThat(commands.get(1).currency()).isEqualTo("AZN");
    }

    @Test
    void transferIsRefusedWhenNoRateCanBeObtained() throws Exception {
        UUID source = UUID.randomUUID();
        when(exchangeRates.convert(any(), any(), any())).thenThrow(new BusinessException(
                TransferErrorCode.EXCHANGE_RATE_UNAVAILABLE, "Exchange rates are temporarily unavailable"));

        mvc.perform(post("/api/v1/transfers").with(customer("heidi")).header("Idempotency-Key", "fx-" + source)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceAccountId": "%s", "targetAccountId": "%s", "amount": 10.00,
                                 "currency": "EUR", "targetCurrency": "AZN"}
                                """.formatted(source, UUID.randomUUID())))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EXCHANGE_RATE_UNAVAILABLE"));

        mvc.perform(get("/api/v1/transfers").with(customer("heidi")))
                .andExpect(jsonPath("$.totalElements").value(0));
        assertThat(redis.hasKey("transfer-service:idempotency:heidi:fx-" + source))
                .as("the key is released so the client can retry").isFalse();
    }

    @Test
    void rejectedDebitFailsTheTransfer() throws Exception {
        UUID source = UUID.randomUUID();
        FakeAccountService.REJECT.put(source, TransferCommandType.DEBIT);

        String id = startTransfer(customer("bob"), source, UUID.randomUUID(), null);

        awaitStatus(id, "FAILED");
        mvc.perform(get("/api/v1/transfers/" + id).with(customer("bob")))
                .andExpect(jsonPath("$.failureReason").value("REJECTED_BY_TEST"));
        assertThat(commandsFor(id)).extracting(TransferCommand::type).containsExactly(TransferCommandType.DEBIT);
    }

    @Test
    void rejectedCreditIsCompensated() throws Exception {
        UUID source = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        FakeAccountService.REJECT.put(target, TransferCommandType.CREDIT);

        String id = startTransfer(teller(), source, target, null);

        awaitStatus(id, "COMPENSATED");
        List<TransferCommand> commands = commandsFor(id);
        assertThat(commands).extracting(TransferCommand::type)
                .containsExactly(TransferCommandType.DEBIT, TransferCommandType.CREDIT, TransferCommandType.REFUND);
        assertThat(commands.getFirst().requiredOwner()).as("staff transfers skip the owner check").isNull();
        assertThat(commands.get(2).accountId()).isEqualTo(source);

        TransferLifecycleEvent outcome = lifecycleEventOf(id);
        assertThat(outcome.status()).isEqualTo("COMPENSATED");
        assertThat(outcome.failureReason()).isEqualTo("REJECTED_BY_TEST");
    }

    @Test
    void idempotencyKeyPreventsDuplicateTransfers() throws Exception {
        UUID source = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        String key = "key-" + UUID.randomUUID();

        String first = startTransfer(customer("carol"), source, target, key);
        mvc.perform(post("/api/v1/transfers").with(customer("carol")).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body(source, target, "25.00")))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(first));

        mvc.perform(post("/api/v1/transfers").with(customer("carol")).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body(source, target, "99.00")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        awaitStatus(first, "COMPLETED");
        assertThat(commandsFor(first)).filteredOn(c -> c.type() == TransferCommandType.DEBIT).hasSize(1);
    }

    @Test
    void concurrentRetriesWithTheSameKeyCreateOneTransfer() throws Exception {
        UUID source = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        String key = "burst-" + UUID.randomUUID();
        int clients = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        try {
            List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return mvc.perform(post("/api/v1/transfers").with(customer("erin")).header("Idempotency-Key", key)
                                    .contentType(MediaType.APPLICATION_JSON).content(body(source, target, "25.00")))
                            .andReturn().getResponse();
                }));
            }
            start.countDown();

            Set<String> ids = new HashSet<>();
            int created = 0;
            for (Future<MockHttpServletResponse> call : calls) {
                MockHttpServletResponse response = call.get(30, TimeUnit.SECONDS);
                if (response.getStatus() == 409) {
                    assertThat(json.readTree(response.getContentAsString()).get("code").asText())
                            .isEqualTo("REQUEST_IN_PROGRESS");
                    continue;
                }
                assertThat(response.getStatus()).isEqualTo(202);
                ids.add(json.readTree(response.getContentAsString()).get("id").asText());
                if (!"true".equals(response.getHeader("Idempotent-Replayed"))) {
                    created++;
                }
            }
            assertThat(created).as("exactly one request creates the transfer").isEqualTo(1);
            assertThat(ids).hasSize(1);
            String id = ids.iterator().next();
            assertThat(redis.opsForValue().get("transfer-service:idempotency:erin:" + key)).isEqualTo(id);

            awaitStatus(id, "COMPLETED");
            assertThat(FakeAccountService.COMMANDS).filteredOn(c -> c.accountId().equals(source)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void accessAndValidationRules() throws Exception {
        UUID account = UUID.randomUUID();
        String id = startTransfer(customer("dave"), account, UUID.randomUUID(), null);

        mvc.perform(get("/api/v1/transfers/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/transfers/" + id).with(customer("mallory")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_FOUND"));
        mvc.perform(get("/api/v1/transfers/" + id).with(teller())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/transfers").with(customer("dave")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(id));

        mvc.perform(post("/api/v1/transfers").with(customer("dave")).contentType(MediaType.APPLICATION_JSON)
                        .content(body(account, account, "1.00")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SAME_ACCOUNT"));
        mvc.perform(post("/api/v1/transfers").with(customer("dave")).contentType(MediaType.APPLICATION_JSON)
                        .content(body(account, UUID.randomUUID(), "0.001")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/transfers").with(customer("dave")).header("Idempotency-Key", "bad key!")
                        .contentType(MediaType.APPLICATION_JSON).content(body(account, UUID.randomUUID(), "1.00")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void malformedEventGoesToDeadLetterTopic() throws Exception {
        String poison = "garbage-" + UUID.randomUUID();
        kafka.send(Topics.TRANSFER_EVENTS, "poison", poison).get();

        try (Consumer<String, String> dlt = consumerFactory.createConsumer("dlt-" + UUID.randomUUID(), null)) {
            dlt.subscribe(List.of(Topics.TRANSFER_EVENTS + Topics.DLT_SUFFIX));
            List<String> values = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                dlt.poll(Duration.ofMillis(500)).forEach(r -> values.add(r.value()));
                return values.contains(poison);
            });
        }
    }

    private String startTransfer(RequestPostProcessor caller, UUID source, UUID target, String key) throws Exception {
        var request = post("/api/v1/transfers").with(caller)
                .contentType(MediaType.APPLICATION_JSON).content(body(source, target, "25.00"));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        String response = mvc.perform(request)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asText();
    }

    /** The final outcome published on transfer.lifecycle for notification-service. */
    private TransferLifecycleEvent lifecycleEventOf(String transferId) {
        try (Consumer<String, String> consumer = consumerFactory.createConsumer("lifecycle-" + UUID.randomUUID(), null)) {
            consumer.subscribe(List.of(Topics.TRANSFER_LIFECYCLE));
            List<TransferLifecycleEvent> found = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    TransferLifecycleEvent event = json.readValue(record.value(), TransferLifecycleEvent.class);
                    if (event.transferId().toString().equals(transferId)) {
                        found.add(event);
                    }
                }
                return !found.isEmpty();
            });
            return found.getFirst();
        }
    }

    private void awaitStatus(String id, String expected) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            String response = mvc.perform(get("/api/v1/transfers/" + id).with(teller()))
                    .andReturn().getResponse().getContentAsString();
            JsonNode transfer = json.readTree(response);
            assertThat(transfer.get("status").asText()).isEqualTo(expected);
        });
    }

    private static List<TransferCommand> commandsFor(String transferId) {
        return FakeAccountService.COMMANDS.stream()
                .filter(c -> c.transferId().toString().equals(transferId))
                .toList();
    }

    private static String body(UUID source, UUID target, String amount) {
        return """
                {"sourceAccountId": "%s", "targetAccountId": "%s", "amount": %s, "currency": "AZN"}
                """.formatted(source, target, amount);
    }

    private static RequestPostProcessor customer(String subject) {
        return jwt().jwt(j -> j.subject(subject)).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private static RequestPostProcessor teller() {
        return jwt().jwt(j -> j.subject("teller")).authorities(new SimpleGrantedAuthority("ROLE_TELLER"));
    }

    /** Stands in for account-service: answers each command and sends every answer twice. */
    @TestConfiguration
    static class FakeAccountService {

        static final List<TransferCommand> COMMANDS = new CopyOnWriteArrayList<>();
        static final Map<UUID, TransferCommandType> REJECT = new ConcurrentHashMap<>();
        private static final Set<UUID> SEEN = ConcurrentHashMap.newKeySet();

        private final KafkaTemplate<String, String> kafka;
        private final ObjectMapper json;

        FakeAccountService(KafkaTemplate<String, String> kafka, ObjectMapper json) {
            this.kafka = kafka;
            this.json = json;
        }

        @KafkaListener(topics = Topics.TRANSFER_COMMANDS, groupId = "fake-account-service")
        void onCommand(String payload) throws Exception {
            TransferCommand command = json.readValue(payload, TransferCommand.class);
            if (!SEEN.add(command.messageId())) {
                return;
            }
            COMMANDS.add(command);
            TransferEvent event = REJECT.get(command.accountId()) == command.type()
                    ? TransferEvent.rejected(command, "REJECTED_BY_TEST")
                    : TransferEvent.succeeded(command);
            String value = json.writeValueAsString(event);
            kafka.send(Topics.TRANSFER_EVENTS, event.transferId().toString(), value).get();
            kafka.send(Topics.TRANSFER_EVENTS, event.transferId().toString(), value).get();
        }
    }
}
