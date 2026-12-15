package com.stockmarket.marketservice.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class StockTest {

    private static final ZoneId MX = ZoneId.of("America/Mexico_City");

    @Test
    void applyPriceKeepsPreviousAndOpenWithinTheSameSession() {
        OffsetDateTime t0 = OffsetDateTime.of(2026, 12, 10, 16, 0, 0, 0, ZoneOffset.UTC); // 10:00 en CDMX
        Stock s = new Stock("AAPL", "Apple", new BigDecimal("100.00"), LocalDate.of(2026, 12, 10), t0);

        s.applyPrice(new BigDecimal("101.50"), t0.plusMinutes(1), MX);
        s.applyPrice(new BigDecimal("99.999"), t0.plusMinutes(2), MX);

        assertThat(s.getOpenPrice()).isEqualByComparingTo("100.00");
        assertThat(s.getPreviousPrice()).isEqualByComparingTo("101.50");
        assertThat(s.getCurrentPrice()).isEqualTo(new BigDecimal("100.00")); // redondeo HALF_UP a 2 decimales
        assertThat(QuoteResponse.from(s).changePercent()).isEqualByComparingTo("0.00");
    }

    @Test
    void newDayInSessionZoneResetsOpenPrice() {
        OffsetDateTime evening = OffsetDateTime.of(2026, 12, 11, 5, 0, 0, 0, ZoneOffset.UTC); // 23:00 del 10 en CDMX
        Stock s = new Stock("AAPL", "Apple", new BigDecimal("100.00"), LocalDate.of(2026, 12, 10), evening);
        s.applyPrice(new BigDecimal("120.00"), evening, MX);
        assertThat(s.getSessionDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(QuoteResponse.from(s).changePercent()).isEqualByComparingTo("20.00");

        OffsetDateTime nextDay = evening.plusHours(2); // 01:00 del 11 en CDMX
        s.applyPrice(new BigDecimal("126.00"), nextDay, MX);

        assertThat(s.getSessionDate()).isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(s.getOpenPrice()).isEqualByComparingTo("120.00");
        assertThat(QuoteResponse.from(s).changePercent()).isEqualByComparingTo("5.00");
        assertThat(QuoteResponse.from(s).change()).isEqualByComparingTo("6.00");
    }

    @Test
    void rejectsNonPositivePrice() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Stock s = new Stock("AAPL", "Apple", new BigDecimal("100.00"), LocalDate.now(MX), now);
        assertThatThrownBy(() -> s.applyPrice(BigDecimal.ZERO, now, MX)).isInstanceOf(IllegalArgumentException.class);
    }
}
