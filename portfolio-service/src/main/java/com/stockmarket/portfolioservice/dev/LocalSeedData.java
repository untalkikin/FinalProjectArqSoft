package com.stockmarket.portfolioservice.dev;

import com.stockmarket.portfolioservice.security.SecurityConfig;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * DATOS DE PRUEBA - SOLO PERFIL {@code local}. Posiciones iniciales de los usuarios semilla del User Service (Ana y
 * Bruno). Se ejecuta en cada arranque, después de Flyway, y es idempotente ({@code ON CONFLICT DO NOTHING}): no
 * duplica ni sobrescribe posiciones que ya cambiaron. No pasa por Flyway, igual que en el User Service.
 *
 * <p>Las posiciones de Ana son las del ejemplo calculado a mano en el README (sección "Cómo se calcula").
 */
@Component
@Profile(SecurityConfig.LOCAL_PROFILE)
public class LocalSeedData implements ApplicationRunner {

    record Seed(UUID userId, String symbol, long quantity, BigDecimal averagePrice) {
    }

    static final List<Seed> SEEDS = List.of(
            new Seed(DevTokenController.ANA_USER_ID, "AAPL", 10, new BigDecimal("180.00")),
            new Seed(DevTokenController.ANA_USER_ID, "MSFT", 2, new BigDecimal("400.00")),
            new Seed(DevTokenController.ANA_USER_ID, "TSLA", 5, new BigDecimal("250.00")),
            new Seed(DevTokenController.BRUNO_USER_ID, "GOOGL", 20, new BigDecimal("150.00")),
            new Seed(DevTokenController.BRUNO_USER_ID, "AMZN", 8, new BigDecimal("175.00")));

    private static final Logger log = LoggerFactory.getLogger(LocalSeedData.class);

    private final JdbcTemplate jdbc;

    public LocalSeedData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int inserted = 0;
        for (Seed seed : SEEDS) {
            inserted += jdbc.update("""
                    INSERT INTO positions (user_id, symbol, quantity, average_price) VALUES (?, ?, ?, ?)
                    ON CONFLICT (user_id, symbol) DO NOTHING""",
                    seed.userId(), seed.symbol(), seed.quantity(), seed.averagePrice());
        }
        log.info("Datos de prueba locales: {} posiciones nuevas (de {})", inserted, SEEDS.size());
    }
}
