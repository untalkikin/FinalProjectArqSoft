package com.stockmarket.marketservice.simulator;

import com.stockmarket.marketservice.config.MarketProperties;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SimulatorConfig {

    private static final Logger log = LoggerFactory.getLogger(SimulatorConfig.class);

    @Bean
    PriceModel priceModel(MarketProperties props) {
        MarketProperties.Simulator sim = props.simulator();
        Random random = sim.seed() != null ? new Random(sim.seed()) : new Random();
        log.info("Simulador: paseo aleatorio ±{}% por tick, mínimo {}, semilla {}", sim.maxStepPercent(),
                sim.minPrice(), sim.seed() != null ? sim.seed() : "aleatoria");
        return new RandomWalkPriceModel(sim.maxStepPercent(), sim.minPrice(), random);
    }
}
