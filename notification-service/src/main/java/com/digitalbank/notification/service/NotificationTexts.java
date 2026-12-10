package com.digitalbank.notification.service;

import com.digitalbank.common.messaging.TransferLifecycleEvent;
import com.digitalbank.notification.model.NotificationType;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

/** Turns a transfer outcome into the text a customer reads. Reason codes never reach the user raw. */
final class NotificationTexts {

    record Text(NotificationType type, String title, String message) {
    }

    private static final Map<String, String> REASONS = Map.of(
            "INSUFFICIENT_FUNDS", "there were not enough funds on the source account",
            "ACCOUNT_NOT_ACTIVE", "one of the accounts is not active",
            "ACCOUNT_NOT_FOUND", "one of the accounts does not exist",
            "NOT_ACCOUNT_OWNER", "the source account does not belong to you",
            "CURRENCY_MISMATCH", "the currency does not match the account");

    private NotificationTexts() {
    }

    static Optional<Text> forOutcome(TransferLifecycleEvent event) {
        String sent = money(event.amount(), event.currency());
        return switch (event.status()) {
            case "COMPLETED" -> Optional.of(new Text(NotificationType.TRANSFER_COMPLETED, "Transfer completed",
                    event.currency().equals(event.creditCurrency())
                            ? "Your transfer of " + sent + " was completed."
                            : "Your transfer of " + sent + " was completed; the recipient received "
                              + money(event.creditAmount(), event.creditCurrency()) + "."));
            case "FAILED" -> Optional.of(new Text(NotificationType.TRANSFER_FAILED, "Transfer not made",
                    "Your transfer of " + sent + " was not made because " + reason(event.failureReason())
                            + ". No money was moved."));
            case "COMPENSATED" -> Optional.of(new Text(NotificationType.TRANSFER_REFUNDED, "Transfer refunded",
                    "Your transfer of " + sent + " could not be delivered because " + reason(event.failureReason())
                            + ". The money was returned to your account."));
            case "COMPENSATION_FAILED" -> Optional.of(new Text(NotificationType.TRANSFER_NEEDS_ATTENTION,
                    "Transfer needs attention",
                    "Your transfer of " + sent + " could not be completed and is being reviewed by the bank. "
                            + "We will contact you; no action is needed from you."));
            default -> Optional.empty();
        };
    }

    private static String reason(String code) {
        return code == null ? "of an unexpected error" : REASONS.getOrDefault(code, "of an error (" + code + ")");
    }

    private static String money(BigDecimal amount, String currency) {
        return amount.setScale(2, java.math.RoundingMode.HALF_EVEN).toPlainString() + " " + currency;
    }
}
