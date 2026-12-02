package com.digitalbank.account.messaging;

import com.digitalbank.account.service.AccountService;
import com.digitalbank.common.error.BusinessException;
import com.digitalbank.common.messaging.Topics;
import com.digitalbank.common.messaging.TransferCommand;
import com.digitalbank.common.messaging.TransferEvent;
import com.digitalbank.messaging.OutboxWriter;
import com.digitalbank.messaging.ProcessedMessages;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes transfer saga commands and reports the outcome.
 * <p>
 * Everything for one command happens in one database transaction: the idempotency mark, the
 * ledger postings and the result event in the outbox. A redelivered command is recognised by its
 * message id and skipped, so money is never moved twice.
 * <p>
 * A business rejection (insufficient funds, closed account, ...) is a normal outcome, not an
 * error: the first transaction rolls back and a second one records the command as processed and
 * stores a "rejected" event. Technical failures (database down, optimistic-lock conflict) are
 * rethrown so Kafka redelivers the command, and after the retries it goes to the dead-letter topic.
 */
@Component
public class TransferCommandListener {

    static final String CONSUMER = "account-service.transfer-commands";
    private static final Logger log = LoggerFactory.getLogger(TransferCommandListener.class);

    private final AccountService accountService;
    private final ProcessedMessages processed;
    private final OutboxWriter outbox;
    private final TransactionTemplate transaction;
    private final ObjectMapper objectMapper;

    public TransferCommandListener(AccountService accountService, ProcessedMessages processed, OutboxWriter outbox,
                                   TransactionTemplate transaction, ObjectMapper objectMapper) {
        this.accountService = accountService;
        this.processed = processed;
        this.outbox = outbox;
        this.transaction = transaction;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = Topics.TRANSFER_COMMANDS)
    public void onCommand(String payload) throws JsonProcessingException {
        TransferCommand command = objectMapper.readValue(payload, TransferCommand.class);
        try {
            transaction.executeWithoutResult(status -> {
                if (!processed.markProcessed(command.messageId(), CONSUMER)) {
                    log.info("Skipping duplicate command {}", command.messageId());
                    return;
                }
                accountService.applyTransferCommand(command);
                publish(TransferEvent.succeeded(command));
            });
        } catch (BusinessException rejection) {
            log.info("Transfer {} {} rejected: {}", command.transferId(), command.type(),
                    rejection.getErrorCode().code());
            transaction.executeWithoutResult(status -> {
                if (processed.markProcessed(command.messageId(), CONSUMER)) {
                    publish(TransferEvent.rejected(command, rejection.getErrorCode().code()));
                }
            });
        }
    }

    private void publish(TransferEvent event) {
        outbox.write(Topics.TRANSFER_EVENTS, event.transferId().toString(), event);
    }
}
