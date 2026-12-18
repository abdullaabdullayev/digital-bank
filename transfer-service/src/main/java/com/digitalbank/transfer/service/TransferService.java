package com.digitalbank.transfer.service;

import com.digitalbank.common.error.BusinessException;
import com.digitalbank.common.messaging.Topics;
import com.digitalbank.common.messaging.TransferCommand;
import com.digitalbank.common.security.Roles;
import com.digitalbank.messaging.OutboxWriter;
import com.digitalbank.transfer.client.ExchangeRateClient;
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

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class TransferService {

    private final TransferRepository transfers;
    private final OutboxWriter outbox;
    private final TransactionTemplate transaction;
    private final IdempotencyGuard idempotencyGuard;
    private final ExchangeRateClient exchangeRates;
    private final TransferMetrics metrics;

    public TransferService(TransferRepository transfers, OutboxWriter outbox, TransactionTemplate transaction,
                           IdempotencyGuard idempotencyGuard, ExchangeRateClient exchangeRates,
                           TransferMetrics metrics) {
        this.metrics = metrics;
        this.transfers = transfers;
        this.outbox = outbox;
        this.transaction = transaction;
        this.idempotencyGuard = idempotencyGuard;
        this.exchangeRates = exchangeRates;
    }

    public record Result(Transfer transfer, boolean replayed) {
    }

    /**
     * Stores the transfer and the first saga command (debit) in one transaction; the outbox relay
     * then sends the command. The HTTP call returns immediately with status {@code PENDING}.
     * <p>
     * With an {@code Idempotency-Key}, a retried request returns the original transfer instead of
     * moving money twice. Reusing a key for a different request is an error.
     * <p>
     * A cross-currency transfer is priced first, through the SOAP exchange-rate service; if no
     * rate can be obtained nothing is stored and the caller gets {@code 503}.
     */
    public Result create(CreateTransferRequest request, Authentication caller, String idempotencyKey) {
        if (request.sourceAccountId().equals(request.targetAccountId())) {
            throw new BusinessException(TransferErrorCode.SAME_ACCOUNT, "Source and target account must differ");
        }
        String initiator = caller.getName();
        if (idempotencyKey == null) {
            return new Result(store(request, caller), false);
        }

        IdempotencyGuard.Claim claim = idempotencyGuard.claim(initiator, idempotencyKey);
        switch (claim.outcome()) {
            case IN_PROGRESS -> throw new BusinessException(TransferErrorCode.REQUEST_IN_PROGRESS,
                    "A request with this Idempotency-Key is still being processed; retry shortly");
            case DONE -> {
                Optional<Transfer> done = transfers.findById(claim.transferId());
                if (done.isPresent()) {
                    return replay(done.get(), request);
                }
            }
            case ACQUIRED, UNAVAILABLE -> {
                // continue below
            }
        }
        boolean claimed = claim.outcome() == IdempotencyGuard.Outcome.ACQUIRED;

        Optional<Transfer> existing = transfers.findByInitiatedByAndIdempotencyKey(initiator, idempotencyKey);
        if (existing.isPresent()) {
            if (claimed) {
                idempotencyGuard.complete(initiator, idempotencyKey, existing.get().getId());
            }
            return replay(existing.get(), request);
        }
        Transfer created;
        try {
            created = store(request, caller, idempotencyKey);
        } catch (DataIntegrityViolationException race) {
            // Redis was unavailable and a concurrent request with the same key won in the database
            return replay(transfers.findByInitiatedByAndIdempotencyKey(initiator, idempotencyKey).orElseThrow(), request);
        } catch (RuntimeException failure) {
            if (claimed) {
                idempotencyGuard.release(initiator, idempotencyKey);
            }
            throw failure;
        }
        if (claimed) {
            idempotencyGuard.complete(initiator, idempotencyKey, created.getId());
        }
        return new Result(created, false);
    }

    private Transfer store(CreateTransferRequest request, Authentication caller) {
        return store(request, caller, null);
    }

    /** Prices the transfer (outside any transaction), then saves it with its first command (debit). */
    private Transfer store(CreateTransferRequest request, Authentication caller, String idempotencyKey) {
        String source = request.sourceCurrencyCode();
        String target = request.targetCurrencyCode();
        BigDecimal creditAmount = request.amount();
        BigDecimal rate = null;
        if (!source.equals(target)) {
            ExchangeRateClient.Conversion conversion = exchangeRates.convert(source, target, request.amount());
            creditAmount = conversion.targetAmount();
            rate = conversion.rate();
        }
        Transfer priced = new Transfer(request.sourceAccountId(), request.targetAccountId(), request.amount(),
                source, creditAmount, target, rate, request.description(), caller.getName(), idempotencyKey);
        // bank staff may move money between any accounts; a customer only from their own
        String requiredOwner = Roles.isStaff(caller) ? null : caller.getName();
        return transaction.execute(status -> {
            Transfer transfer = transfers.saveAndFlush(priced);
            TransferCommand debit = transfer.start(requiredOwner);
            outbox.write(Topics.TRANSFER_COMMANDS, debit.accountId().toString(), debit);
            metrics.started(transfer);
            return transfer;
        });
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
                && existing.getCurrency().equals(request.sourceCurrencyCode())
                && existing.getCreditCurrency().equals(request.targetCurrencyCode());
        if (!sameRequest) {
            throw new BusinessException(TransferErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This Idempotency-Key was already used for a different transfer");
        }
        return new Result(existing, true);
    }
}
