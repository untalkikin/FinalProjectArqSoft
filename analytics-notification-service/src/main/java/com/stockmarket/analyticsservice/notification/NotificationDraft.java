package com.stockmarket.analyticsservice.notification;

import java.util.Objects;
import java.util.UUID;

/** Notificación lista para guardarse. La genera {@link NotificationFactory} a partir de un evento. */
public record NotificationDraft(UUID userId,
                                NotificationType type,
                                String title,
                                String message,
                                String symbol,
                                String sourceEventId) {

    public NotificationDraft {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(sourceEventId, "sourceEventId");
    }
}
