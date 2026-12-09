package com.digitalbank.notification.dto;

import com.digitalbank.notification.model.Notification;
import com.digitalbank.notification.model.NotificationType;

import java.time.Instant;
import java.util.UUID;

public record NotificationResponse(UUID id, NotificationType type, String title, String message, UUID transferId,
                                   boolean read, Instant readAt, Instant createdAt) {

    public static NotificationResponse from(Notification n) {
        return new NotificationResponse(n.getId(), n.getType(), n.getTitle(), n.getMessage(), n.getTransferId(),
                n.isRead(), n.getReadAt(), n.getCreatedAt());
    }
}
