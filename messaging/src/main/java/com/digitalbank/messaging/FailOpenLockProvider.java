package com.digitalbank.messaging;

import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

/**
 * Wraps the Redis lock provider so that a Redis outage does not stop the outbox relay.
 * <p>
 * The lock only saves work (one instance polls instead of all of them); correctness does not
 * depend on it, because rows are still claimed with {@code FOR UPDATE SKIP LOCKED}. So when Redis
 * cannot be reached the task runs without the lock instead of being skipped.
 */
public class FailOpenLockProvider implements LockProvider {

    private static final Logger log = LoggerFactory.getLogger(FailOpenLockProvider.class);
    private static final SimpleLock NO_LOCK = () -> { };

    private final LockProvider delegate;

    public FailOpenLockProvider(LockProvider delegate) {
        this.delegate = delegate;
    }

    @Override
    public Optional<SimpleLock> lock(LockConfiguration configuration) {
        try {
            return delegate.lock(configuration);
        } catch (RuntimeException ex) {
            log.warn("Lock store unavailable, running '{}' without a distributed lock: {}",
                    configuration.getName(), ex.getMessage());
            return Optional.of(NO_LOCK);
        }
    }
}
