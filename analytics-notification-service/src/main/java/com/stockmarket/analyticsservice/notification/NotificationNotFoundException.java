package com.stockmarket.analyticsservice.notification;

import java.util.UUID;

/** No existe o pertenece a otro usuario (no se distingue, para no revelar notificaciones ajenas). */
public class NotificationNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NotificationNotFoundException(UUID notificationId) {
        super("No existe la notificación " + notificationId);
    }
}
