package com.digitalbank.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Transactional outbox, read side: publishes stored messages to Kafka in creation order.
 * <p>
 * Rows are claimed with {@code FOR UPDATE SKIP LOCKED}, so several instances of a service can run
 * the relay at the same time without sending a message twice concurrently. A row is marked as
 * published only after Kafka acknowledged it; if the service crashes in between, the message is
 * sent again on the next poll. With several instances, a ShedLock lock in Redis lets only one of
 * them poll at a time; {@code SKIP LOCKED} keeps it safe even without the lock.
 * <p>
 * Delivery is therefore at-least-once, which is why every consumer
 * is idempotent ({@link ProcessedMessages}). The trace of the original request is continued when
 * the message is published ({@link OutboxTracing}).
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final OutboxTracing tracing;
    private final int batchSize;

    public OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka,
                       TransactionTemplate transaction, OutboxTracing tracing, int batchSize) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = transaction;
        this.tracing = tracing;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${bank.outbox.poll-interval:200ms}")
    @SchedulerLock(name = "outbox-relay", lockAtMostFor = "PT30S")
    public void poll() {
        try {
            Integer sent;
            do {
                sent = transaction.execute(status -> publishBatch());
            } while (sent != null && sent == batchSize);
        } catch (RuntimeException ex) {
            log.warn("Outbox relay failed, will retry on next poll: {}", ex.getMessage());
        }
    }

    /** Publishes one batch; returns how many messages were sent. */
    int publishBatch() {
        List<Row> rows = jdbc.query("""
                        select id, topic, message_key, payload, trace_parent from outbox_messages
                        where published_at is null
                        order by created_at, id
                        limit ? for update skip locked
                        """,
                (rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getString("topic"),
                        rs.getString("message_key"), rs.getString("payload"), rs.getString("trace_parent")),
                batchSize);
        for (Row row : rows) {
            try {
                tracing.inStoredContext(row.traceParent(), "outbox publish " + row.topic(),
                        () -> kafka.send(row.topic(), row.key(), row.payload()))
                        .get(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while publishing outbox message", e);
            } catch (Exception e) {
                throw new IllegalStateException("Kafka did not acknowledge outbox message " + row.id(), e);
            }
            jdbc.update("update outbox_messages set published_at = ? where id = ?",
                    Timestamp.from(Instant.now()), row.id());
        }
        return rows.size();
    }

    private record Row(UUID id, String topic, String key, String payload, String traceParent) {
    }
}
