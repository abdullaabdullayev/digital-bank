package com.digitalbank.account.messaging;

import com.digitalbank.account.IntegrationTest;
import com.digitalbank.account.dto.CreateCustomerRequest;
import com.digitalbank.account.model.Account;
import com.digitalbank.account.model.Customer;
import com.digitalbank.account.repository.AccountRepository;
import com.digitalbank.account.service.AccountService;
import com.digitalbank.account.service.CustomerService;
import com.digitalbank.common.messaging.Topics;
import com.digitalbank.common.messaging.TransferCommand;
import com.digitalbank.common.messaging.TransferCommandType;
import com.digitalbank.common.messaging.TransferEvent;
import com.digitalbank.common.money.Money;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * account-service as a saga participant, over a real Kafka broker: commands go in on
 * {@code transfer.commands}, results come out on {@code transfer.events} through the outbox.
 */
class TransferCommandIntegrationTest extends IntegrationTest {

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    ConsumerFactory<String, String> consumerFactory;

    @Autowired
    ObjectMapper json;

    @Autowired
    CustomerService customers;

    @Autowired
    AccountService accounts;

    @Autowired
    AccountRepository accountRepository;

    @Autowired
    JdbcTemplate jdbc;

    private Consumer<String, String> events;
    private final List<TransferEvent> received = new ArrayList<>();

    @BeforeEach
    void subscribe() {
        events = consumerFactory.createConsumer("test-" + UUID.randomUUID(), null);
        events.subscribe(List.of(Topics.TRANSFER_EVENTS));
    }

    @AfterEach
    void close() {
        events.close();
    }

    @Test
    void debitAndCreditMoveMoneyThroughTransit() throws Exception {
        Account source = account("alice", "100.00");
        Account target = account("bob", "0");
        UUID transferId = UUID.randomUUID();

        send(TransferCommand.of(transferId, TransferCommandType.DEBIT, source.getId(),
                new BigDecimal("30.00"), "AZN", "alice"));
        TransferEvent debited = awaitEvent(transferId, TransferCommandType.DEBIT);
        assertThat(debited.succeeded()).isTrue();

        send(TransferCommand.of(transferId, TransferCommandType.CREDIT, target.getId(),
                new BigDecimal("30.00"), "AZN", null));
        assertThat(awaitEvent(transferId, TransferCommandType.CREDIT).succeeded()).isTrue();

        assertThat(balance(source)).isEqualByComparingTo("70.00");
        assertThat(balance(target)).isEqualByComparingTo("30.00");
        assertLedgerBalanced();
    }

    @Test
    void duplicateCommandIsAppliedOnlyOnce() throws Exception {
        Account source = account("carol", "50.00");
        TransferCommand debit = TransferCommand.of(UUID.randomUUID(), TransferCommandType.DEBIT, source.getId(),
                new BigDecimal("20.00"), "AZN", null);

        send(debit);
        send(debit);
        send(debit);
        awaitEvent(debit.transferId(), TransferCommandType.DEBIT);

        // give the redeliveries time to be (not) processed
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(balance(source)).isEqualByComparingTo("30.00"));
        Integer processedRows = jdbc.queryForObject(
                "select count(*) from processed_messages where message_id = ?", Integer.class, debit.messageId());
        assertThat(processedRows).isEqualTo(1);
        assertThat(received).filteredOn(e -> e.transferId().equals(debit.transferId())).hasSize(1);
    }

    @Test
    void businessRejectionsAreReportedNotRetried() throws Exception {
        Account poor = account("dave", "5.00");
        Account other = account("erin", "100.00");

        UUID insufficient = UUID.randomUUID();
        send(TransferCommand.of(insufficient, TransferCommandType.DEBIT, poor.getId(),
                new BigDecimal("10.00"), "AZN", null));
        assertThat(awaitEvent(insufficient, TransferCommandType.DEBIT).reasonCode()).isEqualTo("INSUFFICIENT_FUNDS");

        UUID notOwner = UUID.randomUUID();
        send(TransferCommand.of(notOwner, TransferCommandType.DEBIT, other.getId(),
                new BigDecimal("1.00"), "AZN", "dave"));
        assertThat(awaitEvent(notOwner, TransferCommandType.DEBIT).reasonCode()).isEqualTo("NOT_ACCOUNT_OWNER");

        UUID wrongCurrency = UUID.randomUUID();
        send(TransferCommand.of(wrongCurrency, TransferCommandType.CREDIT, poor.getId(),
                new BigDecimal("1.00"), "USD", null));
        assertThat(awaitEvent(wrongCurrency, TransferCommandType.CREDIT).reasonCode()).isEqualTo("CURRENCY_MISMATCH");

        UUID unknown = UUID.randomUUID();
        send(TransferCommand.of(unknown, TransferCommandType.CREDIT, UUID.randomUUID(),
                new BigDecimal("1.00"), "AZN", null));
        assertThat(awaitEvent(unknown, TransferCommandType.CREDIT).reasonCode()).isEqualTo("ACCOUNT_NOT_FOUND");

        assertThat(balance(poor)).isEqualByComparingTo("5.00");
        assertThat(balance(other)).isEqualByComparingTo("100.00");
    }

    @Test
    void refundReturnsMoneyFromTransit() throws Exception {
        Account source = account("frank", "40.00");
        UUID transferId = UUID.randomUUID();
        send(TransferCommand.of(transferId, TransferCommandType.DEBIT, source.getId(),
                new BigDecimal("40.00"), "AZN", null));
        awaitEvent(transferId, TransferCommandType.DEBIT);
        assertThat(balance(source)).isEqualByComparingTo("0.00");

        send(TransferCommand.of(transferId, TransferCommandType.REFUND, source.getId(),
                new BigDecimal("40.00"), "AZN", null));
        assertThat(awaitEvent(transferId, TransferCommandType.REFUND).succeeded()).isTrue();
        assertThat(balance(source)).isEqualByComparingTo("40.00");
        assertLedgerBalanced();
    }

    @Test
    void malformedCommandGoesToDeadLetterTopic() throws Exception {
        String poison = "{not valid json " + UUID.randomUUID();
        kafka.send(Topics.TRANSFER_COMMANDS, "poison", poison).get();

        try (Consumer<String, String> dlt = consumerFactory.createConsumer("dlt-" + UUID.randomUUID(), null)) {
            dlt.subscribe(List.of(Topics.TRANSFER_COMMANDS + Topics.DLT_SUFFIX));
            List<String> values = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                dlt.poll(Duration.ofMillis(500)).forEach(r -> values.add(r.value()));
                return values.contains(poison);
            });
        }
    }

    private Account account(String login, String initialBalance) {
        String suffix = Integer.toString(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        // the customer's login is what DEBIT commands check in requiredOwner
        Customer customer = customers.register(new CreateCustomerRequest("K" + suffix, login, "Test",
                login + suffix + "@example.com", null), login);
        Account account = accounts.open(customer.getId(), "AZN");
        if (new BigDecimal(initialBalance).signum() > 0) {
            accounts.deposit(account.getId(), Money.of(initialBalance, "AZN"), "initial");
        }
        return account;
    }

    private void send(TransferCommand command) throws Exception {
        kafka.send(Topics.TRANSFER_COMMANDS, command.accountId().toString(), json.writeValueAsString(command)).get();
    }

    private TransferEvent awaitEvent(UUID transferId, TransferCommandType type) {
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            for (ConsumerRecord<String, String> record : events.poll(Duration.ofMillis(300))) {
                received.add(json.readValue(record.value(), TransferEvent.class));
            }
            return received.stream().anyMatch(e -> e.transferId().equals(transferId) && e.commandType() == type);
        });
        return received.stream()
                .filter(e -> e.transferId().equals(transferId) && e.commandType() == type)
                .findFirst().orElseThrow();
    }

    private BigDecimal balance(Account account) {
        return accountRepository.findById(account.getId()).orElseThrow().getBalance().amount();
    }

    private void assertLedgerBalanced() {
        List<BigDecimal> totals = jdbc.queryForList("select sum(balance) from accounts group by currency", BigDecimal.class);
        assertThat(totals).allSatisfy(t -> assertThat(t).isEqualByComparingTo(BigDecimal.ZERO));
    }
}
