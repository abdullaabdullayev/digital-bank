package com.digitalbank.account.controller;

import com.digitalbank.account.iban.IbanGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class AccountApiIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void fullAccountLifecycle() throws Exception {
        String customerId = createCustomer();
        String accountId = openAccount(customerId, "AZN");

        JsonNode account = read(mvc.perform(get("/api/v1/accounts/" + accountId)).andExpect(status().isOk()).andReturn());
        assertThat(IbanGenerator.isValid(account.get("iban").asText())).isTrue();
        assertThat(account.get("status").asText()).isEqualTo("ACTIVE");

        send("/api/v1/accounts/" + accountId + "/deposits", "{\"amount\": 150.00, \"description\": \"salary\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.direction").value("CREDIT"))
                .andExpect(jsonPath("$.balanceAfter").value(150.00));

        send("/api/v1/accounts/" + accountId + "/withdrawals", "{\"amount\": 40.25}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.direction").value("DEBIT"))
                .andExpect(jsonPath("$.balanceAfter").value(109.75));

        mvc.perform(get("/api/v1/accounts/" + accountId + "/balance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(109.75))
                .andExpect(jsonPath("$.currency").value("AZN"));

        mvc.perform(get("/api/v1/accounts/" + accountId + "/entries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].type").value("WITHDRAWAL"));

        send("/api/v1/accounts/" + accountId + "/close", "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NON_ZERO_BALANCE"));

        send("/api/v1/accounts/" + accountId + "/withdrawals", "{\"amount\": 109.75}").andExpect(status().isOk());

        send("/api/v1/accounts/" + accountId + "/close", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));

        send("/api/v1/accounts/" + accountId + "/deposits", "{\"amount\": 1}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_ACTIVE"));

        assertLedgerBalanced();
    }

    @Test
    void withdrawalBeyondBalanceIsRejected() throws Exception {
        String accountId = openAccount(createCustomer(), "USD");
        send("/api/v1/accounts/" + accountId + "/deposits", "{\"amount\": 10}").andExpect(status().isOk());

        send("/api/v1/accounts/" + accountId + "/withdrawals", "{\"amount\": 10.01}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"))
                .andExpect(jsonPath("$.type").value("urn:digital-bank:error:insufficient-funds"));

        mvc.perform(get("/api/v1/accounts/" + accountId + "/balance")).andExpect(jsonPath("$.balance").value(10.00));
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        String customerId = createCustomer();

        send("/api/v1/accounts", "{\"customerId\": \"" + customerId + "\", \"currency\": \"GBP\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_CURRENCY"));

        String accountId = openAccount(customerId, "EUR");
        send("/api/v1/accounts/" + accountId + "/deposits", "{\"amount\": 1.005}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        send("/api/v1/accounts/" + accountId + "/deposits", "{\"amount\": -5}")
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/v1/accounts/00000000-0000-0000-0000-000000000944"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
        mvc.perform(get("/api/v1/accounts/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void duplicateCustomerIsRejected() throws Exception {
        String body = customerJson("7XYZ99A", "dup@example.com");
        send("/api/v1/customers", body).andExpect(status().isCreated());
        send("/api/v1/customers", body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CUSTOMER_ALREADY_EXISTS"));
    }

    @Test
    void concurrentWithdrawalsNeverOverdrawTheAccount() throws Exception {
        String accountId = openAccount(createCustomer(), "AZN");
        send("/api/v1/accounts/" + accountId + "/deposits", "{\"amount\": 100}").andExpect(status().isOk());

        int requests = 20;
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            tasks.add(() -> send("/api/v1/accounts/" + accountId + "/withdrawals", "{\"amount\": 10}")
                    .andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (Future<Integer> f : pool.invokeAll(tasks)) {
                statuses.add(f.get());
            }
        }

        long succeeded = statuses.stream().filter(s -> s == 200).count();
        assertThat(statuses).allMatch(s -> s == 200 || s == 409 || s == 422);
        assertThat(succeeded).isLessThanOrEqualTo(10);

        BigDecimal balance = new BigDecimal(read(mvc.perform(get("/api/v1/accounts/" + accountId + "/balance"))
                .andReturn()).get("balance").asText());
        assertThat(balance).isEqualByComparingTo(BigDecimal.valueOf(100 - 10 * succeeded));
        assertThat(balance.signum()).isGreaterThanOrEqualTo(0);
        assertLedgerBalanced();
    }

    /** Double-entry invariant: per currency, all balances sum to zero and every stored balance matches its entries. */
    private void assertLedgerBalanced() {
        List<BigDecimal> totals = jdbc.queryForList(
                "select sum(balance) from accounts group by currency", BigDecimal.class);
        assertThat(totals).allSatisfy(t -> assertThat(t).isEqualByComparingTo(BigDecimal.ZERO));

        Integer mismatches = jdbc.queryForObject("""
                select count(*) from accounts a
                where a.balance <> coalesce((select sum(case when e.direction = 'CREDIT' then e.amount else -e.amount end)
                                             from ledger_entries e where e.account_id = a.id), 0)
                """, Integer.class);
        assertThat(mismatches).isZero();
    }

    private String createCustomer() throws Exception {
        int n = ThreadLocalRandom.current().nextInt(1_000_000);
        String nationalId = "C" + String.format("%06d", n);
        MvcResult result = send("/api/v1/customers", customerJson(nationalId, "user" + n + "@example.com"))
                .andExpect(status().isCreated()).andReturn();
        return read(result).get("id").asText();
    }

    private String openAccount(String customerId, String currency) throws Exception {
        MvcResult result = send("/api/v1/accounts",
                "{\"customerId\": \"" + customerId + "\", \"currency\": \"" + currency + "\"}")
                .andExpect(status().isCreated()).andReturn();
        return read(result).get("id").asText();
    }

    private static String customerJson(String nationalId, String email) {
        return """
                {"nationalId": "%s", "firstName": "Test", "lastName": "User", "email": "%s"}
                """.formatted(nationalId, email);
    }

    private ResultActions send(String url, String body) throws Exception {
        return mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode read(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }
}
