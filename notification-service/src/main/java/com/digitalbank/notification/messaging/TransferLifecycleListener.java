package com.digitalbank.notification.messaging;

import com.digitalbank.common.messaging.Topics;
import com.digitalbank.common.messaging.TransferLifecycleEvent;
import com.digitalbank.messaging.ProcessedMessages;
import com.digitalbank.notification.service.NotificationService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates an inbox notification for every finished transfer. Delivery is at-least-once, so the
 * message id is recorded in the same transaction as the notification; a redelivery is skipped.
 * Malformed messages are not retried and go to {@code transfer.lifecycle-dlt}.
 */
@Component
public class TransferLifecycleListener {

    static final String CONSUMER = "notification-service.transfer-lifecycle";
    private static final Logger log = LoggerFactory.getLogger(TransferLifecycleListener.class);

    private final NotificationService notifications;
    private final ProcessedMessages processed;
    private final TransactionTemplate transaction;
    private final ObjectMapper objectMapper;

    public TransferLifecycleListener(NotificationService notifications, ProcessedMessages processed,
                                     TransactionTemplate transaction, ObjectMapper objectMapper) {
        this.notifications = notifications;
        this.processed = processed;
        this.transaction = transaction;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = Topics.TRANSFER_LIFECYCLE)
    public void onEvent(String payload) throws JsonProcessingException {
        TransferLifecycleEvent event = objectMapper.readValue(payload, TransferLifecycleEvent.class);
        transaction.executeWithoutResult(status -> {
            if (!processed.markProcessed(event.messageId(), CONSUMER)) {
                log.info("Skipping duplicate event {}", event.messageId());
                return;
            }
            notifications.record(event).ifPresent(n ->
                    log.info("Notified {} about transfer {} ({})", n.getRecipient(), event.transferId(), n.getType()));
        });
    }
}
