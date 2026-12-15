package com.stockmarket.marketservice.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Random;
import org.junit.jupiter.api.Test;

class RandomWalkPriceModelTest {

    @Test
    void eachStepStaysWithinMaxPercentAndHasTwoDecimals() {
        RandomWalkPriceModel model = new RandomWalkPriceModel(new BigDecimal("2.0"), new BigDecimal("1.00"), new Random(7));
        BigDecimal price = new BigDecimal("100.00");
        for (int i = 0; i < 5_000; i++) {
            BigDecimal next = model.nextPrice("AAPL", price);
            // 2 % del precio + medio centavo de redondeo
            BigDecimal limit = price.multiply(new BigDecimal("0.02")).add(new BigDecimal("0.005"));
            assertThat(next.subtract(price).abs()).isLessThanOrEqualTo(limit);
            assertThat(next.scale()).isEqualTo(2);
            price = next;
        }
    }

    @Test
    void sameSeedGivesSameSequence() {
        RandomWalkPriceModel a = new RandomWalkPriceModel(new BigDecimal("2.0"), new BigDecimal("1.00"), new Random(42));
        RandomWalkPriceModel b = new RandomWalkPriceModel(new BigDecimal("2.0"), new BigDecimal("1.00"), new Random(42));
        BigDecimal pa = new BigDecimal("150.00");
        BigDecimal pb = pa;
        for (int i = 0; i < 100; i++) {
            pa = a.nextPrice("MSFT", pa);
            pb = b.nextPrice("MSFT", pb);
            assertThat(pa).isEqualTo(pb);
        }
    }

    @Test
    void neverGoesBelowMinPrice() {
        RandomWalkPriceModel model = new RandomWalkPriceModel(new BigDecimal("50"), new BigDecimal("1.00"), new Random(1));
        BigDecimal price = new BigDecimal("1.00");
        for (int i = 0; i < 1_000; i++) {
            price = model.nextPrice("TSLA", price);
            assertThat(price).isGreaterThanOrEqualTo(new BigDecimal("1.00"));
        }
    }
}
