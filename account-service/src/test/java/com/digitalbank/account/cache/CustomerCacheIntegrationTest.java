package com.digitalbank.account.cache;

import com.digitalbank.account.IntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Customer profiles are cached in Redis and evicted when the owner changes them. */
class CustomerCacheIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void profileIsServedFromCacheAndEvictedOnUpdate() throws Exception {
        String login = "cache-" + UUID.randomUUID();
        String id = register(login);
        String byId = "account-service:v1:customers::" + id;
        String byLogin = "account-service:v1:customers-by-login::" + login;

        mvc.perform(get("/api/v1/customers/" + id).with(customer(login))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/customers/me").with(customer(login))).andExpect(status().isOk());
        assertThat(redis.hasKey(byId)).isTrue();
        assertThat(redis.hasKey(byLogin)).isTrue();
        assertThat(redis.opsForValue().get(byId)).contains("\"firstName\":\"Test\"").doesNotContain("@class");
        assertThat(redis.getExpire(byId)).isPositive();

        // a change made behind the service's back is not seen while the entry lives: proof of a cache hit
        jdbc.update("update customers set first_name = 'Direct' where id = ?::uuid", id);
        mvc.perform(get("/api/v1/customers/" + id).with(customer(login)))
                .andExpect(jsonPath("$.firstName").value("Test"));

        mvc.perform(put("/api/v1/customers/" + id + "/contact").with(customer(login))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "Updated", "lastName": "User", "email": "%s@example.com"}
                                """.formatted(login)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Updated"));
        assertThat(redis.hasKey(byId)).isFalse();
        assertThat(redis.hasKey(byLogin)).isFalse();

        mvc.perform(get("/api/v1/customers/" + id).with(customer(login)))
                .andExpect(jsonPath("$.firstName").value("Updated"));
        mvc.perform(get("/api/v1/customers/me").with(customer(login)))
                .andExpect(jsonPath("$.firstName").value("Updated"));
    }

    @Test
    void missingProfileIsNotCached() throws Exception {
        String login = "nobody-" + UUID.randomUUID();
        mvc.perform(get("/api/v1/customers/me").with(customer(login)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CUSTOMER_NOT_FOUND"));
        assertThat(redis.hasKey("account-service:v1:customers-by-login::" + login)).isFalse();
    }

    @Test
    void contactUpdateRules() throws Exception {
        String owner = "owner-" + UUID.randomUUID();
        String other = "other-" + UUID.randomUUID();
        String id = register(owner);
        register(other);

        String takenEmail = """
                {"firstName": "A", "lastName": "B", "email": "%s@example.com"}
                """.formatted(other);
        mvc.perform(put("/api/v1/customers/" + id + "/contact").with(customer(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(takenEmail))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CUSTOMER_ALREADY_EXISTS"));
        mvc.perform(put("/api/v1/customers/" + id + "/contact").with(customer(other))
                        .contentType(MediaType.APPLICATION_JSON).content(takenEmail))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/customers/" + id + "/contact").with(customer(owner))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"firstName\": \"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private String register(String login) throws Exception {
        String nationalId = "K" + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
        String response = mvc.perform(post("/api/v1/customers").with(customer(login))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nationalId": "%s", "firstName": "Test", "lastName": "User", "email": "%s@example.com"}
                                """.formatted(nationalId, login)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asText();
    }
}
