package com.stockmarket.analyticsservice.notification;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationRepository {

    private final JdbcTemplate jdbc;

    public NotificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(NotificationDraft draft) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notifications (notification_id, user_id, type, title, message, symbol, source_event_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, draft.userId(), draft.type().name(), draft.title(), draft.message(), draft.symbol(),
                draft.sourceEventId());
        return id;
    }

    public List<NotificationView> findByUser(UUID userId, boolean unreadOnly, int limit) {
        String sql = "SELECT * FROM notifications WHERE user_id = ?"
                + (unreadOnly ? " AND read_at IS NULL" : "")
                + " ORDER BY created_at DESC, notification_id LIMIT ?";
        return jdbc.query(sql, NotificationRepository::map, userId, limit);
    }

    public long countUnread(UUID userId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM notifications WHERE user_id = ? AND read_at IS NULL", Long.class, userId);
        return count == null ? 0 : count;
    }

    /** Marca como leída solo si pertenece al usuario. Vacío si no existe o es de otro usuario. */
    public Optional<NotificationView> markRead(UUID userId, UUID notificationId, Instant now) {
        jdbc.update("""
                UPDATE notifications SET read_at = ?
                WHERE notification_id = ? AND user_id = ? AND read_at IS NULL
                """, Timestamp.from(now), notificationId, userId);
        return jdbc.query("SELECT * FROM notifications WHERE notification_id = ? AND user_id = ?",
                NotificationRepository::map, notificationId, userId).stream().findFirst();
    }

    private static NotificationView map(ResultSet rs, int rowNum) throws SQLException {
        Timestamp readAt = rs.getTimestamp("read_at");
        return new NotificationView(
                rs.getObject("notification_id", UUID.class),
                NotificationType.valueOf(rs.getString("type")),
                rs.getString("title"),
                rs.getString("message"),
                rs.getString("symbol"),
                rs.getString("source_event_id"),
                rs.getTimestamp("created_at").toInstant(),
                readAt != null,
                readAt != null ? readAt.toInstant() : null);
    }
}
