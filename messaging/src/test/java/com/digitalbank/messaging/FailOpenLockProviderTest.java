package com.digitalbank.messaging;

import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

class FailOpenLockProviderTest {

    private final LockConfiguration config =
            new LockConfiguration(Instant.now(), "outbox-relay", Duration.ofSeconds(30), Duration.ZERO);

    @Test
    void returnsTheDelegatesAnswer() {
        SimpleLock lock = () -> { };
        assertThat(new FailOpenLockProvider(c -> Optional.of(lock)).lock(config)).containsSame(lock);
        assertThat(new FailOpenLockProvider(c -> Optional.empty()).lock(config))
                .as("held by another instance: skip this run").isEmpty();
    }

    @Test
    void runsWithoutALockWhenTheLockStoreIsDown() {
        FailOpenLockProvider provider = new FailOpenLockProvider(c -> {
            throw new IllegalStateException("Redis is down");
        });

        Optional<SimpleLock> lock = provider.lock(config);

        assertThat(lock).isPresent();
        assertThatNoException().isThrownBy(() -> lock.get().unlock());
    }
}
