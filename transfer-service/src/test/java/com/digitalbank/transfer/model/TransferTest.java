package com.digitalbank.transfer.model;

import com.digitalbank.common.messaging.TransferCommand;
import com.digitalbank.common.messaging.TransferCommandType;
import com.digitalbank.common.messaging.TransferEvent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransferTest {

    private final UUID source = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();

    @Test
    void happyPathDebitThenCreditCompletes() {
        Transfer transfer = newTransfer();
        TransferCommand debit = transfer.start("alice");

        assertThat(debit.type()).isEqualTo(TransferCommandType.DEBIT);
        assertThat(debit.accountId()).isEqualTo(source);
        assertThat(debit.requiredOwner()).isEqualTo("alice");

        TransferCommand credit = transfer.apply(TransferEvent.succeeded(debit)).orElseThrow();
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.DEBITED);
        assertThat(credit.type()).isEqualTo(TransferCommandType.CREDIT);
        assertThat(credit.accountId()).isEqualTo(target);
        assertThat(credit.requiredOwner()).isNull();

        assertThat(transfer.apply(TransferEvent.succeeded(credit))).isEmpty();
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(transfer.getStatus().isFinal()).isTrue();
    }

    @Test
    void crossCurrencyCreditsTheConvertedAmountAndRefundsTheOriginal() {
        Transfer transfer = new Transfer(source, target, new BigDecimal("100.00"), "usd",
                new BigDecimal("170.00"), "azn", new BigDecimal("1.700000"), null, "alice", null);
        TransferCommand debit = transfer.start(null);
        assertThat(debit.amount()).isEqualByComparingTo("100.00");
        assertThat(debit.currency()).isEqualTo("USD");

        TransferCommand credit = transfer.apply(TransferEvent.succeeded(debit)).orElseThrow();
        assertThat(credit.amount()).isEqualByComparingTo("170.00");
        assertThat(credit.currency()).isEqualTo("AZN");

        TransferCommand refund = transfer.apply(TransferEvent.rejected(credit, "CURRENCY_MISMATCH")).orElseThrow();
        assertThat(refund.amount()).isEqualByComparingTo("100.00");
        assertThat(refund.currency()).isEqualTo("USD");
        assertThat(transfer.isCrossCurrency()).isTrue();
    }

    @Test
    void conversionWithoutRateIsRejected() {
        assertThatThrownBy(() -> new Transfer(source, target, BigDecimal.TEN, "USD", BigDecimal.TEN, "AZN", null,
                null, "u", null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectedDebitFailsWithoutFurtherSteps() {
        Transfer transfer = newTransfer();
        TransferCommand debit = transfer.start(null);

        assertThat(transfer.apply(TransferEvent.rejected(debit, "INSUFFICIENT_FUNDS"))).isEmpty();

        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(transfer.getFailureReason()).isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void rejectedCreditIsCompensatedWithRefund() {
        Transfer transfer = newTransfer();
        TransferCommand debit = transfer.start(null);
        TransferCommand credit = transfer.apply(TransferEvent.succeeded(debit)).orElseThrow();

        TransferCommand refund = transfer.apply(TransferEvent.rejected(credit, "ACCOUNT_NOT_ACTIVE")).orElseThrow();
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.COMPENSATING);
        assertThat(refund.type()).isEqualTo(TransferCommandType.REFUND);
        assertThat(refund.accountId()).isEqualTo(source);
        assertThat(refund.amount()).isEqualByComparingTo("25.00");

        transfer.apply(TransferEvent.succeeded(refund));
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.COMPENSATED);
        assertThat(transfer.getFailureReason()).isEqualTo("ACCOUNT_NOT_ACTIVE");
    }

    @Test
    void failedRefundNeedsManualAction() {
        Transfer transfer = newTransfer();
        TransferCommand credit = transfer.apply(TransferEvent.succeeded(transfer.start(null))).orElseThrow();
        TransferCommand refund = transfer.apply(TransferEvent.rejected(credit, "ACCOUNT_NOT_ACTIVE")).orElseThrow();

        transfer.apply(TransferEvent.rejected(refund, "ACCOUNT_NOT_ACTIVE"));

        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.COMPENSATION_FAILED);
    }

    @Test
    void outOfOrderEventIsRefused() {
        Transfer transfer = newTransfer();
        TransferCommand debit = transfer.start(null);
        TransferCommand credit = transfer.apply(TransferEvent.succeeded(debit)).orElseThrow();

        assertThatThrownBy(() -> transfer.apply(TransferEvent.succeeded(debit)))
                .isInstanceOf(IllegalTransitionException.class);
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.DEBITED);

        transfer.apply(TransferEvent.succeeded(credit));
        assertThatThrownBy(() -> transfer.apply(TransferEvent.rejected(credit, "X")))
                .isInstanceOf(IllegalTransitionException.class);
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.COMPLETED);
    }

    @Test
    void rejectsInvalidTransfers() {
        assertThatThrownBy(() -> new Transfer(source, source, BigDecimal.TEN, "AZN", null, "u", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Transfer(source, target, BigDecimal.ZERO, "AZN", null, "u", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private Transfer newTransfer() {
        return new Transfer(source, target, new BigDecimal("25.00"), "azn", "rent", "alice", null);
    }
}
