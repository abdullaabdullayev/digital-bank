package com.digitalbank.transfer.service;

import com.digitalbank.common.error.BusinessException;
import com.digitalbank.common.messaging.Topics;
import com.digitalbank.common.messaging.TransferCommand;
import com.digitalbank.common.security.Roles;
import com.digitalbank.messaging.OutboxWriter;
import com.digitalbank.transfer.dto.CreateTransferRequest;
import com.digitalbank.transfer.exception.TransferErrorCode;
import com.digitalbank.transfer.model.Transfer;
import com.digitalbank.transfer.repository.TransferRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class TransferService {

    private final TransferRepository transfers;
    private final OutboxWriter outbox;
    private final TransactionTemplate transaction;

    public TransferService(TransferRepository transfers, OutboxWriter outbox, TransactionTemplate transaction) {
        this.transfers = transfers;
        this.outbox = outbox;
        this.transaction = transaction;
    }

    public record Result(Transfer transfer, boolean replayed) {
    }

    /**
     * Stores the transfer and the first saga command (debit) in one transaction; the outbox relay
     * then sends the command. The HTTP call returns immediately with status {@code PENDING}.
     * <p>
     * With an {@code Idempotency-Key}, a retried request returns the original transfer instead of
     * moving money twice. Reusing a key for a different request is an error.
     */
    public Result create(CreateTransferRequest request, Authentication caller, String idempotencyKey) {
        if (request.sourceAccountId().equals(request.targetAccountId())) {
            throw new BusinessException(TransferErrorCode.SAME_ACCOUNT, "Source and target account must differ");
        }
        String initiator = caller.getName();
        if (idempotencyKey != null) {
            Optional<Transfer> existing = transfers.findByInitiatedByAndIdempotencyKey(initiator, idempotencyKey);
            if (existing.isPresent()) {
                return replay(existing.get(), request);
            }
        }
        // bank staff may move money between any accounts; a customer only from their own
        String requiredOwner = Roles.isStaff(caller) ? null : initiator;
        try {
            Transfer created = transaction.execute(status -> {
                Transfer transfer = transfers.saveAndFlush(new Transfer(request.sourceAccountId(),
                        request.targetAccountId(), request.amount(), request.currency(), request.description(),
                        initiator, idempotencyKey));
                TransferCommand debit = transfer.start(requiredOwner);
                outbox.write(Topics.TRANSFER_COMMANDS, debit.accountId().toString(), debit);
                return transfer;
            });
            return new Result(created, false);
        } catch (DataIntegrityViolationException race) {
            // two concurrent requests with the same key: the other one won
            if (idempotencyKey == null) {
                throw race;
            }
            return replay(transfers.findByInitiatedByAndIdempotencyKey(initiator, idempotencyKey).orElseThrow(), request);
        }
    }

    @Transactional(readOnly = true)
    public Transfer get(UUID id, Authentication caller) {
        return transfers.findById(id)
                // someone else's transfer looks exactly like a missing one
                .filter(t -> Roles.isStaff(caller) || t.getInitiatedBy().equals(caller.getName()))
                .orElseThrow(() -> new BusinessException(TransferErrorCode.TRANSFER_NOT_FOUND,
                        "Transfer " + id + " does not exist", Map.of("transferId", id)));
    }

    @Transactional(readOnly = true)
    public Page<Transfer> list(Authentication caller, Pageable pageable) {
        return Roles.isStaff(caller)
                ? transfers.findAllByOrderByCreatedAtDesc(pageable)
                : transfers.findByInitiatedByOrderByCreatedAtDesc(caller.getName(), pageable);
    }

    private static Result replay(Transfer existing, CreateTransferRequest request) {
        boolean sameRequest = existing.getSourceAccountId().equals(request.sourceAccountId())
                && existing.getTargetAccountId().equals(request.targetAccountId())
                && existing.getAmount().compareTo(request.amount()) == 0
                && existing.getCurrency().equalsIgnoreCase(request.currency());
        if (!sameRequest) {
            throw new BusinessException(TransferErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This Idempotency-Key was already used for a different transfer");
        }
        return new Result(existing, true);
    }
}
