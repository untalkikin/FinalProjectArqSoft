package com.stockmarket.userservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stockmarket.userservice.flyway.LegacyLocalSeedFlywayCustomizer;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Gestión de Flyway sobre una misma base: arranque con y sin perfil local, y transición de bases creadas con la
 * versión 0.1.0 (cuyo historial contiene la migración repetible de datos de prueba ya retirada).
 */
class FlywayTransitionTest {

    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>(PostgresTestcontainersConfig.IMAGE);

    JdbcTemplate jdbc;

    @BeforeAll
    static void start() {
        PG.start();
    }

    @AfterAll
    static void stop() {
        PG.stop();
    }

    @BeforeEach
    void resetDatabase() {
        DriverManagerDataSource ds = new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public");
    }

    private FluentConfiguration strict() {
        return Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())
                .locations("classpath:db/migration");
    }

    /** Recrea una base 0.1.0: V1 + la repetible de datos de prueba registrada en el historial. */
    private void createLegacyDatabase() {
        Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())
                .locations("classpath:db/migration", "classpath:legacy-0.1.0")
                .target("1").load().migrate();
        jdbc.update("UPDATE user_profiles SET display_name = 'Editado por el usuario' "
                + "WHERE user_id = '11111111-1111-4111-8111-111111111111'");
    }

    private ConfigurableApplicationContext startApp(String profile) {
        // Argumentos de línea de comandos: tienen prioridad sobre application-local.yml, igual que DB_URL, etc.
        List<String> args = new java.util.ArrayList<>(List.of(
                "--server.port=0",
                "--spring.datasource.url=" + PG.getJdbcUrl(),
                "--spring.datasource.username=" + PG.getUsername(),
                "--spring.datasource.password=" + PG.getPassword()));
        if (profile != null) {
            args.add("--spring.profiles.active=" + profile);
        } else {
            args.addAll(List.of(
                    "--app.security.jwt.jwk-set-uri=" + TestJwks.jwkSetUri(),
                    "--app.security.jwt.issuer=" + TestJwks.ISSUER,
                    "--app.security.jwt.audiences=" + TestJwks.AUDIENCE));
        }
        return new SpringApplicationBuilder(UserServiceApplication.class).run(args.toArray(String[]::new));
    }

    @Test
    void freshDatabaseUsesStrictValidation() {
        strict().load().migrate();
        assertThat(versions()).containsExactly("1", "2", "3");
        // Sin historial heredado no se relaja nada: una migración repetible desaparecida sí se detecta.
        jdbc.update("INSERT INTO flyway_schema_history (installed_rank, version, description, type, script, "
                + "checksum, installed_by, execution_time, success) VALUES (99, NULL, 'otra', 'SQL', "
                + "'R__otra.sql', 1, 'test', 0, true)");
        FluentConfiguration config = strict();
        new LegacyLocalSeedFlywayCustomizer().customize(config);
        assertThatThrownBy(() -> config.load().migrate()).isInstanceOf(FlywayValidateException.class);
    }

    @Test
    void legacyDatabaseFailsStrictValidationButMigratesWithCustomizerPreservingData() {
        createLegacyDatabase();
        assertThatThrownBy(() -> strict().load().migrate()).isInstanceOf(FlywayValidateException.class);

        FluentConfiguration config = strict();
        new LegacyLocalSeedFlywayCustomizer().customize(config);
        config.load().migrate();

        assertThat(versions()).containsExactly("1", "2", "3");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profiles", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT display_name FROM user_profiles WHERE user_id = "
                + "'11111111-1111-4111-8111-111111111111'", String.class)).isEqualTo("Editado por el usuario");
    }

    @Test
    void flywayRepairCompletesTheTransitionAndStrictValidationPasses() {
        createLegacyDatabase();
        FluentConfiguration config = strict();
        new LegacyLocalSeedFlywayCustomizer().customize(config);
        config.load().migrate();

        strict().load().repair();

        FluentConfiguration after = strict();
        new LegacyLocalSeedFlywayCustomizer().customize(after);
        assertThat(after.getIgnoreMigrationPatterns()).extracting(Object::toString)
                .doesNotContain("repeatable:missing");
        after.load().migrate();
        strict().load().validate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profiles", Long.class)).isEqualTo(2);
    }

    @Test
    void appStartsWithAndWithoutLocalProfileOnSameDatabase() {
        createLegacyDatabase();
        for (String profile : new String[] {"local", null, "local", null}) {
            try (ConfigurableApplicationContext ctx = startApp(profile)) {
                assertThat(ctx.isRunning()).isTrue();
            }
        }
        assertThat(versions()).containsExactly("1", "2", "3");
        // Ana y Bruno (heredados) + el administrador de prueba que añade LocalSeedData.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profiles", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identities", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_credentials", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT display_name FROM user_profiles WHERE user_id = "
                + "'11111111-1111-4111-8111-111111111111'", String.class)).isEqualTo("Editado por el usuario");
    }

    @Test
    void appStartsWithAndWithoutLocalProfileOnFreshDatabase() {
        for (String profile : new String[] {null, "local", null}) {
            try (ConfigurableApplicationContext ctx = startApp(profile)) {
                assertThat(ctx.isRunning()).isTrue();
            }
        }
        assertThat(versions()).containsExactly("1", "2", "3");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profiles", Long.class)).isEqualTo(3);
    }

    private List<String> versions() {
        return jdbc.queryForList("SELECT version FROM flyway_schema_history "
                + "WHERE version IS NOT NULL AND success ORDER BY installed_rank", String.class);
    }
}
