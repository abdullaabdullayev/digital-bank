package com.digitalbank.notification.service;

import com.digitalbank.common.messaging.TransferLifecycleEvent;
import com.digitalbank.notification.model.NotificationType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationTextsTest {

    @Test
    void completedSameCurrency() {
        NotificationTexts.Text text = NotificationTexts.forOutcome(event("COMPLETED", "25.00", "AZN", "25.00", "AZN", null))
                .orElseThrow();
        assertThat(text.type()).isEqualTo(NotificationType.TRANSFER_COMPLETED);
        assertThat(text.message()).isEqualTo("Your transfer of 25.00 AZN was completed.");
    }

    @Test
    void completedCrossCurrencyMentionsWhatTheRecipientGot() {
        NotificationTexts.Text text = NotificationTexts.forOutcome(event("COMPLETED", "100", "USD", "170", "AZN", null))
                .orElseThrow();
        assertThat(text.message()).contains("100.00 USD", "received 170.00 AZN");
    }

    @Test
    void failuresAreExplainedWithoutRawCodes() {
        assertThat(NotificationTexts.forOutcome(event("FAILED", "5.00", "AZN", "5.00", "AZN", "INSUFFICIENT_FUNDS"))
                .orElseThrow().message())
                .contains("not enough funds", "No money was moved")
                .doesNotContain("INSUFFICIENT_FUNDS");
        assertThat(NotificationTexts.forOutcome(event("COMPENSATED", "5.00", "AZN", "5.00", "AZN", "ACCOUNT_NOT_ACTIVE"))
                .orElseThrow())
                .satisfies(t -> {
                    assertThat(t.type()).isEqualTo(NotificationType.TRANSFER_REFUNDED);
                    assertThat(t.message()).contains("returned to your account");
                });
        assertThat(NotificationTexts.forOutcome(event("COMPENSATION_FAILED", "5.00", "AZN", "5.00", "AZN", "X"))
                .orElseThrow().type()).isEqualTo(NotificationType.TRANSFER_NEEDS_ATTENTION);
    }

    @Test
    void unknownStatusIsIgnored() {
        assertThat(NotificationTexts.forOutcome(event("PENDING", "1.00", "AZN", "1.00", "AZN", null))).isEmpty();
    }

    private static TransferLifecycleEvent event(String status, String amount, String currency, String credit,
                                                String creditCurrency, String reason) {
        return TransferLifecycleEvent.of(UUID.randomUUID(), status, "alice", UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal(amount), currency, new BigDecimal(credit), creditCurrency, reason);
    }
}
