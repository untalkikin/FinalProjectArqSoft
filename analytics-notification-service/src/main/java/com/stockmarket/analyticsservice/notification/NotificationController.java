package com.stockmarket.analyticsservice.notification;

import com.stockmarket.analyticsservice.error.InvalidRequestException;
import com.stockmarket.analyticsservice.security.CurrentUser;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Notificaciones del usuario autenticado. Cada usuario solo ve y modifica las suyas: el {@code userId} sale
 * siempre del JWT, nunca de la URL.
 */
@RestController
public class NotificationController {

    private static final int MAX_LIMIT = 100;

    private final NotificationRepository repository;
    private final CurrentUser currentUser;
    private final Clock clock;

    public NotificationController(NotificationRepository repository, CurrentUser currentUser, Clock clock) {
        this.repository = repository;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    @GetMapping(path = "/api/v1/notifications", produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationList list(@AuthenticationPrincipal Jwt jwt,
                                 @RequestParam(name = "unreadOnly", defaultValue = "false") boolean unreadOnly,
                                 @RequestParam(name = "limit", defaultValue = "20") int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new InvalidRequestException(List.of(
                    new InvalidRequestException.Error("limit", "debe estar entre 1 y " + MAX_LIMIT)));
        }
        UUID userId = currentUser.userId(jwt);
        return new NotificationList(userId, repository.countUnread(userId),
                repository.findByUser(userId, unreadOnly, limit));
    }

    /** Marca una notificación como leída (idempotente). 404 si no existe o es de otro usuario. */
    @PatchMapping(path = "/api/v1/notifications/{notificationId}/read", produces = MediaType.APPLICATION_JSON_VALUE)
    public NotificationView markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID notificationId) {
        UUID userId = currentUser.userId(jwt);
        return repository.markRead(userId, notificationId, clock.instant())
                .orElseThrow(() -> new NotificationNotFoundException(notificationId));
    }

    public record NotificationList(UUID userId, long unreadCount, List<NotificationView> items) {
    }
}
