package com.digitalbank.account.security;

import com.digitalbank.account.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who may do what: anonymous callers, customers (own data only) and staff. */
class AccessControlIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Test
    void anonymousCallIsRejectedWithProblemJson() throws Exception {
        mvc.perform(get("/api/v1/accounts/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void healthAndApiDocsArePublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.keycloak-token.scheme").value("bearer"));
    }

    @Test
    void customerRegistersThemselvesAndSeesOnlyOwnData() throws Exception {
        String alice = "alice-" + UUID.randomUUID();
        String bob = "bob-" + UUID.randomUUID();

        mvc.perform(get("/api/v1/customers/me").with(customer(alice)))
                .andExpect(status().isNotFound());

        // keycloakUserId in the body is ignored for customers: they are always linked to themselves
        String aliceId = create("/api/v1/customers", customer(alice),
                customerJson("someone-else"));
        mvc.perform(get("/api/v1/customers/me").with(customer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(aliceId))
                .andExpect(jsonPath("$.onlineAccess").value(true));

        String accountId = create("/api/v1/accounts", customer(alice),
                "{\"customerId\": \"" + aliceId + "\", \"currency\": \"AZN\"}");

        mvc.perform(get("/api/v1/accounts/" + accountId).with(customer(alice))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/accounts/" + accountId + "/balance").with(customer(alice))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/accounts/" + accountId + "/entries").with(customer(alice))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/customers/" + aliceId + "/accounts").with(customer(alice))).andExpect(status().isOk());

        // another customer gets 403 for every one of alice's resources
        mvc.perform(get("/api/v1/accounts/" + accountId).with(customer(bob)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/api/v1/customers/" + aliceId).with(customer(bob))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/accounts").with(customer(bob)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\": \"" + aliceId + "\", \"currency\": \"AZN\"}"))
                .andExpect(status().isForbidden());

        // a non-existent account looks the same as someone else's: no probing of ids
        mvc.perform(get("/api/v1/accounts/" + UUID.randomUUID()).with(customer(alice)))
                .andExpect(status().isForbidden());

        // a customer cannot register a second profile
        mvc.perform(post("/api/v1/customers").with(customer(alice)).contentType(MediaType.APPLICATION_JSON)
                        .content(customerJson(null)))
                .andExpect(status().isConflict());
    }

    @Test
    void cashOperationsRequireStaff() throws Exception {
        String owner = "owner-" + UUID.randomUUID();
        String customerId = create("/api/v1/customers", customer(owner), customerJson(null));
        String accountId = create("/api/v1/accounts", customer(owner),
                "{\"customerId\": \"" + customerId + "\", \"currency\": \"USD\"}");

        for (String operation : new String[] {"deposits", "withdrawals"}) {
            mvc.perform(post("/api/v1/accounts/" + accountId + "/" + operation).with(customer(owner))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 5}"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/v1/accounts/" + accountId + "/close").with(customer(owner)))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/accounts/" + accountId + "/deposits").with(teller())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\": 5}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/accounts/" + accountId + "/balance").with(user("admin-sub", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(5.00));
    }

    @Test
    void tokenWithoutBankRoleCannotRegister() throws Exception {
        mvc.perform(post("/api/v1/customers").with(user("x", "SOMETHING_ELSE"))
                        .contentType(MediaType.APPLICATION_JSON).content(customerJson(null)))
                .andExpect(status().isForbidden());
    }

    private String create(String url, RequestPostProcessor caller, String body) throws Exception {
        String response = mvc.perform(post(url).with(caller).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asText();
    }

    private static String customerJson(String keycloakUserId) {
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        return """
                {"nationalId": "Z%s", "firstName": "Test", "lastName": "User",
                 "email": "%s@example.com", "keycloakUserId": %s}
                """.formatted(suffix, suffix.toLowerCase(),
                keycloakUserId == null ? "null" : "\"" + keycloakUserId + "\"");
    }
}
