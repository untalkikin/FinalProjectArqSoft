package com.stockmarket.userservice.auth;

import com.stockmarket.userservice.auth.AuthDtos.AccountResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Acceso a {@code user_credentials} (y a su perfil). SQL explícito para usar {@code ON CONFLICT} de PostgreSQL. */
@Repository
public class UserAccountRepository {

    /** Credenciales para verificar el login. El hash nunca sale de este servicio. */
    public record Credentials(UUID userId, String email, String passwordHash, Role role) {
    }

    private static final String ACCOUNT_SELECT = """
            SELECT p.user_id, c.email, p.display_name, c.role, p.created_at, p.updated_at
            FROM user_profiles p LEFT JOIN user_credentials c ON c.user_id = p.user_id
            """;

    private final JdbcTemplate jdbc;

    public UserAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Inserta las credenciales si el email está libre. Entre registros simultáneos del mismo email, PostgreSQL hace
     * esperar al segundo hasta que el primero confirme; entonces no inserta nada.
     *
     * @return {@code true} si esta llamada registró el email
     */
    public boolean insertIfEmailFree(UUID userId, String email, String passwordHash, Role role) {
        return jdbc.update("""
                INSERT INTO user_credentials (user_id, email, password_hash, role) VALUES (?, ?, ?, ?)
                ON CONFLICT (email) DO NOTHING""", userId, email, passwordHash, role.name()) == 1;
    }

    public Optional<Credentials> findByEmail(String email) {
        return jdbc.query("SELECT user_id, email, password_hash, role FROM user_credentials WHERE email = ?",
                rs -> rs.next()
                        ? Optional.of(new Credentials(rs.getObject("user_id", UUID.class), rs.getString("email"),
                                rs.getString("password_hash"), Role.valueOf(rs.getString("role"))))
                        : Optional.<Credentials>empty(),
                email);
    }

    public Optional<AccountResponse> findAccount(UUID userId) {
        return jdbc.query(ACCOUNT_SELECT + " WHERE p.user_id = ?",
                rs -> rs.next() ? Optional.of(map(rs)) : Optional.<AccountResponse>empty(), userId);
    }

    public List<AccountResponse> listAccounts(int limit, int offset) {
        return jdbc.query(ACCOUNT_SELECT + " ORDER BY p.created_at, p.user_id LIMIT ? OFFSET ?",
                (rs, n) -> map(rs), limit, offset);
    }

    /** @return {@code false} si el usuario no tiene cuenta local (sin credenciales no hay rol que cambiar) */
    public boolean updateRole(UUID userId, Role role) {
        return jdbc.update("UPDATE user_credentials SET role = ? WHERE user_id = ?", role.name(), userId) == 1;
    }

    private static AccountResponse map(ResultSet rs) throws SQLException {
        String role = rs.getString("role");
        return new AccountResponse(
                rs.getObject("user_id", UUID.class),
                rs.getString("email"),
                rs.getString("display_name"),
                role == null ? null : Role.valueOf(role),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }
}
