package com.digitalbank.transfer.service;

import com.digitalbank.transfer.model.Transfer;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;

/**
 * Business metrics of the transfer saga, for dashboards and alerts:
 * <ul>
 *   <li>{@code bank.transfers.started} - transfers accepted, by {@code cross_currency};</li>
 *   <li>{@code bank.transfers.finished} - by final {@code status} and {@code cross_currency};</li>
 *   <li>{@code bank.transfer.duration} - time from creation to the final state, by {@code status}.</li>
 * </ul>
 * Counted only after the transaction commits, so a rolled-back step is never counted.
 */
@Component
public class TransferMetrics {

    private final MeterRegistry registry;

    public TransferMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void started(Transfer transfer) {
        afterCommit(() -> Counter.builder("bank.transfers.started")
                .description("Transfers accepted")
                .tag("cross_currency", String.valueOf(transfer.isCrossCurrency()))
                .register(registry)
                .increment());
    }

    public void finished(Transfer transfer) {
        String status = transfer.getStatus().name();
        Duration duration = Duration.between(transfer.getCreatedAt(), Instant.now());
        afterCommit(() -> {
            Counter.builder("bank.transfers.finished")
                    .description("Transfers that reached a final state")
                    .tag("status", status)
                    .tag("cross_currency", String.valueOf(transfer.isCrossCurrency()))
                    .register(registry)
                    .increment();
            Timer.builder("bank.transfer.duration")
                    .description("Time from creation to the final state of the saga")
                    .tag("status", status)
                    .register(registry)
                    .record(duration);
        });
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
