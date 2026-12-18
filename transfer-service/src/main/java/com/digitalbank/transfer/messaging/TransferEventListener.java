package com.digitalbank.transfer.messaging;

import com.digitalbank.common.messaging.Topics;
import com.digitalbank.common.messaging.TransferEvent;
import com.digitalbank.messaging.OutboxWriter;
import com.digitalbank.messaging.ProcessedMessages;
import com.digitalbank.transfer.model.IllegalTransitionException;
import com.digitalbank.transfer.model.Transfer;
import com.digitalbank.transfer.model.TransferStatus;
import com.digitalbank.transfer.repository.TransferRepository;
import com.digitalbank.transfer.service.TransferMetrics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Saga orchestrator: reacts to the outcome of each command and issues the next one.
 * <p>
 * The idempotency mark, the new transfer state and the next command (in the outbox) are stored
 * in one transaction, so a crash at any point either keeps everything or redoes everything.
 * When the saga ends, a {@link com.digitalbank.common.messaging.TransferLifecycleEvent} is
 * published as well, for services outside the saga.
 */
@Component
public class TransferEventListener {

    static final String CONSUMER = "transfer-service.transfer-events";
    private static final Logger log = LoggerFactory.getLogger(TransferEventListener.class);

    private final TransferRepository transfers;
    private final ProcessedMessages processed;
    private final OutboxWriter outbox;
    private final TransactionTemplate transaction;
    private final ObjectMapper objectMapper;
    private final TransferMetrics metrics;

    public TransferEventListener(TransferRepository transfers, ProcessedMessages processed, OutboxWriter outbox,
                                 TransactionTemplate transaction, ObjectMapper objectMapper, TransferMetrics metrics) {
        this.metrics = metrics;
        this.transfers = transfers;
        this.processed = processed;
        this.outbox = outbox;
        this.transaction = transaction;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = Topics.TRANSFER_EVENTS)
    public void onEvent(String payload) throws JsonProcessingException {
        TransferEvent event = objectMapper.readValue(payload, TransferEvent.class);
        transaction.executeWithoutResult(status -> {
            if (!processed.markProcessed(event.messageId(), CONSUMER)) {
                log.info("Skipping duplicate event {}", event.messageId());
                return;
            }
            Transfer transfer = transfers.findById(event.transferId()).orElse(null);
            if (transfer == null) {
                log.warn("Event {} refers to unknown transfer {}", event.messageId(), event.transferId());
                return;
            }
            try {
                transfer.apply(event).ifPresent(next ->
                        outbox.write(Topics.TRANSFER_COMMANDS, next.accountId().toString(), next));
            } catch (IllegalTransitionException ex) {
                log.warn("Ignoring out-of-order event {}: {}", event.messageId(), ex.getMessage());
                return;
            }
            if (transfer.getStatus().isFinal()) {
                // in the same transaction: the outcome is announced exactly when it is stored
                outbox.write(Topics.TRANSFER_LIFECYCLE, transfer.getId().toString(), transfer.outcome());
                metrics.finished(transfer);
            }
            if (transfer.getStatus() == TransferStatus.COMPENSATION_FAILED) {
                log.error("Transfer {} could not be compensated ({}); manual action required",
                        transfer.getId(), event.reasonCode());
            } else {
                log.info("Transfer {} is now {}", transfer.getId(), transfer.getStatus());
            }
        });
    }
}
