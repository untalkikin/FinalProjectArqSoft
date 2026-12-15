package com.stockmarket.marketservice.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PriceMathTest {

    @Test
    void changePercentAgainstReference() {
        assertThat(PriceMath.changePercent(new BigDecimal("110.00"), new BigDecimal("100.00")))
                .isEqualByComparingTo("10.00");
        assertThat(PriceMath.changePercent(new BigDecimal("94.50"), new BigDecimal("100.00")))
                .isEqualByComparingTo("-5.50");
        assertThat(PriceMath.changePercent(new BigDecimal("100.00"), new BigDecimal("100.00")))
                .isEqualByComparingTo("0.00");
    }

    @Test
    void changePercentRoundsHalfUpToTwoDecimals() {
        // (190.95 - 190) / 190 * 100 = 0.50000 ; (101 - 300) / 300 * 100 = -66.333...
        assertThat(PriceMath.changePercent(new BigDecimal("190.95"), new BigDecimal("190.00")))
                .isEqualTo(new BigDecimal("0.50"));
        assertThat(PriceMath.changePercent(new BigDecimal("101.00"), new BigDecimal("300.00")))
                .isEqualTo(new BigDecimal("-66.33"));
    }

    @Test
    void absoluteChangeHasPriceScale() {
        assertThat(PriceMath.change(new BigDecimal("94.5"), new BigDecimal("100.00"))).isEqualTo(new BigDecimal("-5.50"));
    }

    @Test
    void referenceMustBePositive() {
        assertThatThrownBy(() -> PriceMath.changePercent(BigDecimal.TEN, BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
