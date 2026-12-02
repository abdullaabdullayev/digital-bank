package com.digitalbank.messaging;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/**
 * Idempotent consumer support.
 * <p>
 * Kafka (and the outbox) deliver at least once, so the same message can arrive twice. A consumer
 * calls {@link #markProcessed} in the same transaction as its business change: the first call
 * inserts the message id and returns {@code true}; a redelivery hits the primary key and returns
 * {@code false}, and the consumer skips it. If the business change rolls back, so does the mark,
 * and the message will be processed again.
 */
public class ProcessedMessages {

    private final JdbcTemplate jdbc;

    public ProcessedMessages(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return {@code true} if this is the first time {@code consumer} sees {@code messageId} */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID messageId, String consumer) {
        int inserted = jdbc.update("""
                insert into processed_messages (message_id, consumer, processed_at)
                values (?, ?, ?)
                on conflict do nothing
                """, messageId, consumer, Timestamp.from(Instant.now()));
        return inserted == 1;
    }
}
