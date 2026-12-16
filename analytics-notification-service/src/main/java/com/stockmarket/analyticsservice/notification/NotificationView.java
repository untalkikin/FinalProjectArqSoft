package com.stockmarket.analyticsservice.notification;

import java.time.Instant;
import java.util.UUID;

/** Notificación tal como la ve el usuario ({@code GET /api/v1/notifications}). */
public record NotificationView(UUID notificationId,
                               NotificationType type,
                               String title,
                               String message,
                               String symbol,
                               String sourceEventId,
                               Instant createdAt,
                               boolean read,
                               Instant readAt) {
}
