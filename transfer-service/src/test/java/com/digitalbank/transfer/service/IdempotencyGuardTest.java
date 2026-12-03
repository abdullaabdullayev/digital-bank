package com.digitalbank.transfer.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdempotencyGuardTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final IdempotencyGuard guard = new IdempotencyGuard(redis);
    private final String key = IdempotencyGuard.redisKey("alice", "k1");

    IdempotencyGuardTest() {
        when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void firstCallerAcquiresTheKey() {
        when(values.setIfAbsent(key, "IN_PROGRESS", IdempotencyGuard.IN_PROGRESS_TTL)).thenReturn(true);

        assertThat(guard.claim("alice", "k1").outcome()).isEqualTo(IdempotencyGuard.Outcome.ACQUIRED);
    }

    @Test
    void duplicateWhileRunningIsInProgress() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        when(values.get(key)).thenReturn("IN_PROGRESS");

        assertThat(guard.claim("alice", "k1").outcome()).isEqualTo(IdempotencyGuard.Outcome.IN_PROGRESS);
    }

    @Test
    void duplicateAfterCompletionReturnsTheTransferId() {
        UUID id = UUID.randomUUID();
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        when(values.get(key)).thenReturn(id.toString());

        IdempotencyGuard.Claim claim = guard.claim("alice", "k1");

        assertThat(claim.outcome()).isEqualTo(IdempotencyGuard.Outcome.DONE);
        assertThat(claim.transferId()).isEqualTo(id);
    }

    @Test
    void completeStoresTheResultForADay() {
        UUID id = UUID.randomUUID();
        guard.complete("alice", "k1", id);

        verify(values).set(eq(key), eq(id.toString()), eq(Duration.ofHours(24)));
    }

    @Test
    void redisOutageFallsBackToTheDatabase() {
        RedisConnectionFailureException down = new RedisConnectionFailureException("connection refused");
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenThrow(down);
        when(redis.delete(anyString())).thenThrow(down);
        org.mockito.Mockito.doThrow(down).when(values).set(anyString(), anyString(), any(Duration.class));

        assertThat(guard.claim("alice", "k1").outcome()).isEqualTo(IdempotencyGuard.Outcome.UNAVAILABLE);
        assertThatNoException().isThrownBy(() -> guard.complete("alice", "k1", UUID.randomUUID()));
        assertThatNoException().isThrownBy(() -> guard.release("alice", "k1"));
    }
}
