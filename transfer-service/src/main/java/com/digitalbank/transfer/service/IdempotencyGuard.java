package com.digitalbank.transfer.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * First line of defence for {@code Idempotency-Key}: a short-lived claim in Redis.
 * <p>
 * The first request claims the key with {@code SET NX} (atomic: exactly one caller wins) and,
 * once the transfer is stored, replaces the claim with the transfer id for 24 hours. A concurrent
 * duplicate that arrives while the first one is still running is stopped here, before it reaches
 * the database. The unique constraint on {@code (initiated_by, idempotency_key)} remains the
 * second line: if Redis is down, {@link Claim#UNAVAILABLE} is returned and the request is handled
 * by the database alone, so the API keeps working.
 */
@Component
public class IdempotencyGuard {

    static final Duration IN_PROGRESS_TTL = Duration.ofSeconds(30);
    static final Duration RESULT_TTL = Duration.ofHours(24);
    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final Logger log = LoggerFactory.getLogger(IdempotencyGuard.class);

    private final StringRedisTemplate redis;

    public IdempotencyGuard(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public enum Outcome { ACQUIRED, IN_PROGRESS, DONE, UNAVAILABLE }

    /** @param transferId set when {@code outcome} is {@link Outcome#DONE} */
    public record Claim(Outcome outcome, UUID transferId) {
        static final Claim UNAVAILABLE = new Claim(Outcome.UNAVAILABLE, null);
    }

    public Claim claim(String initiator, String key) {
        try {
            String redisKey = redisKey(initiator, key);
            Boolean acquired = redis.opsForValue().setIfAbsent(redisKey, IN_PROGRESS, IN_PROGRESS_TTL);
            if (Boolean.TRUE.equals(acquired)) {
                return new Claim(Outcome.ACQUIRED, null);
            }
            String value = redis.opsForValue().get(redisKey);
            if (value == null) {
                // the claim expired between the two calls: let the database decide
                return Claim.UNAVAILABLE;
            }
            return IN_PROGRESS.equals(value)
                    ? new Claim(Outcome.IN_PROGRESS, null)
                    : new Claim(Outcome.DONE, UUID.fromString(value));
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable for idempotency check, falling back to the database: {}", ex.getMessage());
            return Claim.UNAVAILABLE;
        }
    }

    public void complete(String initiator, String key, UUID transferId) {
        try {
            redis.opsForValue().set(redisKey(initiator, key), transferId.toString(), RESULT_TTL);
        } catch (DataAccessException ex) {
            log.warn("Could not store idempotency result in Redis: {}", ex.getMessage());
        }
    }

    /** Frees the key after a failed request so the client can retry it. */
    public void release(String initiator, String key) {
        try {
            redis.delete(redisKey(initiator, key));
        } catch (DataAccessException ex) {
            log.warn("Could not release idempotency key in Redis: {}", ex.getMessage());
        }
    }

    static String redisKey(String initiator, String key) {
        return "transfer-service:idempotency:" + initiator + ":" + key;
    }
}
