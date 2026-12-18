package com.digitalbank.notification.service;

import com.digitalbank.common.error.BusinessException;
import com.digitalbank.common.messaging.TransferLifecycleEvent;
import com.digitalbank.notification.exception.NotificationErrorCode;
import com.digitalbank.notification.model.Notification;
import com.digitalbank.notification.repository.NotificationRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;
    private final Clock clock;
    private final MeterRegistry meters;

    public NotificationService(NotificationRepository notifications, Clock clock, MeterRegistry meters) {
        this.meters = meters;
        this.notifications = notifications;
        this.clock = clock;
    }

    /**
     * Stores the inbox message for a transfer outcome. Runs inside the listener's transaction,
     * together with the idempotency mark; the unique {@code (transfer_id, type)} constraint is a
     * second guard against duplicates.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Notification> record(TransferLifecycleEvent event) {
        Optional<NotificationTexts.Text> text = NotificationTexts.forOutcome(event);
        if (text.isEmpty()) {
            log.warn("No notification for transfer {} in status {}", event.transferId(), event.status());
            return Optional.empty();
        }
        if (notifications.existsByTransferIdAndType(event.transferId(), text.get().type())) {
            return Optional.empty();
        }
        Notification saved = notifications.save(new Notification(event.initiatedBy(), text.get().type(),
                text.get().title(), text.get().message(), event.transferId()));
        meters.counter("bank.notifications.created", "type", saved.getType().name()).increment();
        return Optional.of(saved);
    }

    @Transactional(readOnly = true)
    public Page<Notification> inbox(String recipient, boolean unreadOnly, Pageable pageable) {
        return unreadOnly
                ? notifications.findByRecipientAndReadAtIsNullOrderByCreatedAtDesc(recipient, pageable)
                : notifications.findByRecipientOrderByCreatedAtDesc(recipient, pageable);
    }

    @Transactional(readOnly = true)
    public long unreadCount(String recipient) {
        return notifications.countByRecipientAndReadAtIsNull(recipient);
    }

    @Transactional
    public Notification markRead(UUID id, String recipient) {
        Notification notification = notifications.findByIdAndRecipient(id, recipient)
                // someone else's notification looks exactly like a missing one
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.NOTIFICATION_NOT_FOUND,
                        "Notification " + id + " does not exist", Map.of("notificationId", id)));
        notification.markRead(Instant.now(clock));
        return notification;
    }

    @Transactional
    public int markAllRead(String recipient) {
        return notifications.markAllRead(recipient, Instant.now(clock));
    }
}
