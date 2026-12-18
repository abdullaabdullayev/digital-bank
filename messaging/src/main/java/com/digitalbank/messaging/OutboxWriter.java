package com.digitalbank.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/**
 * Transactional outbox, write side.
 * <p>
 * Publishing to Kafka directly inside a database transaction is unsafe: the commit can succeed
 * while the send fails (a lost message), or the send can succeed while the commit fails (a message
 * about something that never happened). Instead the message is inserted into
 * {@code outbox_messages} in the <em>same</em> transaction as the business change, and
 * {@link OutboxRelay} publishes it afterwards. Either both are stored or neither is.
 */
public class OutboxWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final OutboxTracing tracing;

    public OutboxWriter(JdbcTemplate jdbc, ObjectMapper objectMapper, OutboxTracing tracing) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.tracing = tracing;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void write(String topic, String key, Object message) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Message cannot be serialized: " + message.getClass(), e);
        }
        jdbc.update("""
                insert into outbox_messages (id, topic, message_key, payload, created_at, trace_parent)
                values (?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), topic, key, payload, Timestamp.from(Instant.now()),
                tracing.currentTraceParent());
    }
}
