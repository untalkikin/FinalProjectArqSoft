package com.stockmarket.marketservice.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PriceAlertTest {

    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 10, 16, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void inferredConditionDependsOnCurrentPrice() {
        assertThat(AlertCondition.inferFrom(new BigDecimal("105"), new BigDecimal("100"))).isEqualTo(AlertCondition.ABOVE);
        assertThat(AlertCondition.inferFrom(new BigDecimal("100.00"), new BigDecimal("100"))).isEqualTo(AlertCondition.ABOVE);
        assertThat(AlertCondition.inferFrom(new BigDecimal("95"), new BigDecimal("100"))).isEqualTo(AlertCondition.BELOW);
    }

    @Test
    void conditionsIncludeTheTargetPrice() {
        assertThat(AlertCondition.ABOVE.isMet(new BigDecimal("105.00"), new BigDecimal("104.99"))).isFalse();
        assertThat(AlertCondition.ABOVE.isMet(new BigDecimal("105.00"), new BigDecimal("105"))).isTrue();
        assertThat(AlertCondition.BELOW.isMet(new BigDecimal("95.00"), new BigDecimal("95.01"))).isFalse();
        assertThat(AlertCondition.BELOW.isMet(new BigDecimal("95.00"), new BigDecimal("95.00"))).isTrue();
    }

    @Test
    void triggersOnlyOnce() {
        PriceAlert alert = new PriceAlert(UUID.randomUUID(), "AAPL", new BigDecimal("105.00"), AlertCondition.ABOVE, NOW);

        assertThat(alert.triggerIfMet(new BigDecimal("104.00"), NOW)).isFalse();
        assertThat(alert.getStatus()).isEqualTo(AlertStatus.ACTIVE);

        assertThat(alert.triggerIfMet(new BigDecimal("106.00"), NOW.plusSeconds(5))).isTrue();
        assertThat(alert.triggerIfMet(new BigDecimal("107.00"), NOW.plusSeconds(10))).isFalse();

        assertThat(alert.getStatus()).isEqualTo(AlertStatus.TRIGGERED);
        assertThat(alert.getTriggeredPrice()).isEqualByComparingTo("106.00");
        assertThat(alert.getTriggeredAt()).isEqualTo(NOW.plusSeconds(5));
    }

    @Test
    void cancelledAlertNeverTriggersAndCannotBeCancelledAgain() {
        PriceAlert alert = new PriceAlert(UUID.randomUUID(), "AAPL", new BigDecimal("95.00"), AlertCondition.BELOW, NOW);
        alert.cancel(NOW);

        assertThat(alert.triggerIfMet(new BigDecimal("90.00"), NOW)).isFalse();
        assertThat(alert.getStatus()).isEqualTo(AlertStatus.CANCELLED);
        assertThatThrownBy(() -> alert.cancel(NOW)).isInstanceOf(IllegalStateException.class);
    }
}
