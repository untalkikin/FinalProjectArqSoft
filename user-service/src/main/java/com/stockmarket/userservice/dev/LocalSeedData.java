package com.stockmarket.userservice.dev;

import com.stockmarket.userservice.auth.Role;
import com.stockmarket.userservice.security.JwtProperties;
import com.stockmarket.userservice.security.SecurityConfig;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * DATOS DE PRUEBA - SOLO PERFIL {@code local}. Se ejecuta en cada arranque, después de Flyway, y es idempotente
 * ({@code ON CONFLICT DO NOTHING}): no duplica perfiles ni sobrescribe cambios. No pasa por Flyway, así que no deja
 * rastro en {@code flyway_schema_history} y la misma base sirve con y sin el perfil local.
 */
@Component
@Profile(SecurityConfig.LOCAL_PROFILE)
public class LocalSeedData implements ApplicationRunner {

    public static final String ANA_SUBJECT = "local-ana";
    public static final String BRUNO_SUBJECT = "local-bruno";
    public static final String ADMIN_SUBJECT = "local-admin";

    /**
     * Usuario de prueba. Los UUID y los {@code sub} son los mismos que usan Market, Order, Wallet y Analytics en local.
     * Las contraseñas son FICTICIAS y solo existen con el perfil local.
     */
    record Seed(UUID userId, String subject, String displayName, String email, String password, Role role) {
    }

    static final List<Seed> SEEDS = List.of(
            new Seed(UUID.fromString("11111111-1111-4111-8111-111111111111"), ANA_SUBJECT,
                    "[PRUEBA] Ana Inversionista", "ana@stockmarket.local", "Ana12345", Role.INVERSIONISTA),
            new Seed(UUID.fromString("22222222-2222-4222-8222-222222222222"), BRUNO_SUBJECT,
                    "[PRUEBA] Bruno Trader", "bruno@stockmarket.local", "Bruno12345", Role.INVERSIONISTA),
            new Seed(UUID.fromString("33333333-3333-4333-8333-333333333333"), ADMIN_SUBJECT,
                    "[PRUEBA] Admin", "admin@stockmarket.local", "Admin12345", Role.ADMIN));

    private static final Logger log = LoggerFactory.getLogger(LocalSeedData.class);

    private final JdbcTemplate jdbc;
    private final JwtProperties jwt;
    private final PasswordEncoder passwordEncoder;

    public LocalSeedData(JdbcTemplate jdbc, JwtProperties jwt, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.jwt = jwt;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int profiles = 0;
        int links = 0;
        int credentials = 0;
        for (Seed seed : SEEDS) {
            profiles += jdbc.update("""
                    INSERT INTO user_profiles (user_id, display_name) VALUES (?, ?)
                    ON CONFLICT (user_id) DO NOTHING""", seed.userId(), seed.displayName());
            links += jdbc.update("""
                    INSERT INTO user_identities (issuer, subject, user_id) VALUES (?, ?, ?)
                    ON CONFLICT DO NOTHING""", jwt.issuer(), seed.subject(), seed.userId());
            // Solo se calcula el hash si falta la cuenta: no se cambia una contraseña o un rol ya existentes.
            Integer existing = jdbc.queryForObject(
                    "SELECT count(*) FROM user_credentials WHERE user_id = ? OR email = ?",
                    Integer.class, seed.userId(), seed.email());
            if (existing != null && existing == 0) {
                credentials += jdbc.update("""
                        INSERT INTO user_credentials (user_id, email, password_hash, role) VALUES (?, ?, ?, ?)
                        ON CONFLICT DO NOTHING""",
                        seed.userId(), seed.email(), passwordEncoder.encode(seed.password()), seed.role().name());
            }
        }
        log.info("Datos de prueba locales: {} perfiles, {} vinculaciones y {} cuentas nuevas (iss={})",
                profiles, links, credentials, jwt.issuer());
    }
}
