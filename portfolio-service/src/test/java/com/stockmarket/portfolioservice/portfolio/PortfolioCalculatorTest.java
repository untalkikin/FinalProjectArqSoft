package com.stockmarket.portfolioservice.portfolio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cálculos del rendimiento (sin Docker). Cada caso indica la cuenta hecha a mano. */
class PortfolioCalculatorTest {

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    @Test
    void positionWithGain() {
        // 10 × 180.00 = 1800.00 ; 10 × 191.35 = 1913.50 ; 1913.50 − 1800.00 = 113.50 ; 113.50 / 1800 × 100 = 6.305… → 6.31
        PositionValuation p = PortfolioCalculator.valuePosition(new Holding("AAPL", 10, d("180.00")), d("191.35"));

        assertThat(p.costBasis()).isEqualTo(d("1800.00"));
        assertThat(p.marketValue()).isEqualTo(d("1913.50"));
        assertThat(p.unrealizedPnL()).isEqualTo(d("113.50"));
        assertThat(p.returnPercent()).isEqualTo(d("6.31"));
        assertThat(p.averagePrice()).isEqualTo(d("180.00"));
        assertThat(p.currentPrice()).isEqualTo(d("191.35"));
    }

    @Test
    void positionWithLoss() {
        // 5 × 250.00 = 1250.00 ; 5 × 220.00 = 1100.00 ; −150.00 ; −150 / 1250 × 100 = −12.00
        PositionValuation p = PortfolioCalculator.valuePosition(new Holding("TSLA", 5, d("250.00")), d("220.00"));

        assertThat(p.unrealizedPnL()).isEqualTo(d("-150.00"));
        assertThat(p.returnPercent()).isEqualTo(d("-12.00"));
    }

    @Test
    void positionAtCostHasZeroReturn() {
        PositionValuation p = PortfolioCalculator.valuePosition(new Holding("MSFT", 3, d("410.00")), d("410.00"));

        assertThat(p.unrealizedPnL()).isEqualTo(d("0.00"));
        assertThat(p.returnPercent()).isEqualTo(d("0.00"));
    }

    @Test
    void amountsRoundHalfUpAndPnLMatchesTheRoundedFigures() {
        // costo 3 × 33.3333 = 99.9999 → 100.00 ; valor 3 × 33.335 = 100.005 → 100.01 ; ganancia 0.01 ; 0.01 %
        PositionValuation p = PortfolioCalculator.valuePosition(new Holding("AMZN", 3, d("33.3333")), d("33.335"));

        assertThat(p.costBasis()).isEqualTo(d("100.00"));
        assertThat(p.marketValue()).isEqualTo(d("100.01"));
        assertThat(p.unrealizedPnL()).isEqualTo(d("0.01"));
        assertThat(p.returnPercent()).isEqualTo(d("0.01"));
    }

    @Test
    void portfolioTotalsAndOrderByMarketValue() {
        // AAPL 10 @ 180 → 1900.00 ; MSFT 2 @ 400 → 820.00 ; TSLA 5 @ 250 → 1100.00
        List<Holding> holdings = List.of(
                new Holding("MSFT", 2, d("400.00")),
                new Holding("AAPL", 10, d("180.00")),
                new Holding("TSLA", 5, d("250.00")));
        Map<String, BigDecimal> prices = Map.of("AAPL", d("190.00"), "MSFT", d("410.00"), "TSLA", d("220.00"));

        PortfolioValuation v = PortfolioCalculator.value(holdings, prices);

        assertThat(v.positions()).extracting(PositionValuation::symbol).containsExactly("AAPL", "TSLA", "MSFT");
        // costo 1800 + 800 + 1250 = 3850.00 ; valor 1900 + 820 + 1100 = 3820.00 ; −30.00 ; −30 / 3850 × 100 = −0.78
        assertThat(v.totals().costBasis()).isEqualTo(d("3850.00"));
        assertThat(v.totals().marketValue()).isEqualTo(d("3820.00"));
        assertThat(v.totals().unrealizedPnL()).isEqualTo(d("-30.00"));
        assertThat(v.totals().returnPercent()).isEqualTo(d("-0.78"));
    }

    @Test
    void totalReturnIsNotTheAverageOfPositionReturns() {
        // Promedio simple de 5.56 %, 2.50 % y −12.00 % sería −1.31 %; el rendimiento real del dinero invertido es −0.78 %.
        PortfolioValuation v = PortfolioCalculator.value(
                List.of(new Holding("AAPL", 10, d("180.00")), new Holding("MSFT", 2, d("400.00")),
                        new Holding("TSLA", 5, d("250.00"))),
                Map.of("AAPL", d("190.00"), "MSFT", d("410.00"), "TSLA", d("220.00")));

        assertThat(v.positions()).extracting(PositionValuation::returnPercent)
                .containsExactly(d("5.56"), d("-12.00"), d("2.50"));
        assertThat(v.totals().returnPercent()).isEqualTo(d("-0.78"));
    }

    @Test
    void weightIsTheShareOfTotalMarketValue() {
        // 1900 / 3820 = 49.74 % ; 1100 / 3820 = 28.80 % ; 820 / 3820 = 21.47 %
        PortfolioValuation v = PortfolioCalculator.value(
                List.of(new Holding("AAPL", 10, d("180.00")), new Holding("MSFT", 2, d("400.00")),
                        new Holding("TSLA", 5, d("250.00"))),
                Map.of("AAPL", d("190.00"), "MSFT", d("410.00"), "TSLA", d("220.00")));

        assertThat(v.positions()).extracting(PositionValuation::weightPercent)
                .containsExactly(d("49.74"), d("28.80"), d("21.47"));
    }

    @Test
    void equalValuesAreOrderedBySymbol() {
        PortfolioValuation v = PortfolioCalculator.value(
                List.of(new Holding("MSFT", 1, d("90.00")), new Holding("AAPL", 2, d("40.00"))),
                Map.of("MSFT", d("100.00"), "AAPL", d("50.00")));

        assertThat(v.positions()).extracting(PositionValuation::symbol).containsExactly("AAPL", "MSFT");
    }

    @Test
    void emptyPortfolioHasZeroTotals() {
        PortfolioValuation v = PortfolioCalculator.value(List.of(), Map.of());

        assertThat(v.positions()).isEmpty();
        assertThat(v.totals().costBasis()).isEqualTo(d("0.00"));
        assertThat(v.totals().marketValue()).isEqualTo(d("0.00"));
        assertThat(v.totals().unrealizedPnL()).isEqualTo(d("0.00"));
        assertThat(v.totals().returnPercent()).isEqualTo(d("0.00"));
    }

    @Test
    void missingPriceIsRejected() {
        assertThatThrownBy(() -> PortfolioCalculator.value(
                List.of(new Holding("AAPL", 1, d("100.00"))), Map.of("MSFT", d("100.00"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AAPL");
    }

    @Test
    void negativePriceIsRejected() {
        assertThatThrownBy(() -> PortfolioCalculator.valuePosition(new Holding("AAPL", 1, d("100.00")), d("-1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void averagePriceAfterSecondBuyIsWeighted() {
        // (10 × 180 + 10 × 200) / 20 = 190.0000 ; (3 × 100 + 1 × 101) / 4 = 401 / 4 = 100.2500
        assertThat(PortfolioCalculator.averagePriceAfterBuy(10, d("180.00"), 10, d("200.00")))
                .isEqualTo(d("190.0000"));
        assertThat(PortfolioCalculator.averagePriceAfterBuy(3, d("100.00"), 1, d("101.00")))
                .isEqualTo(d("100.2500"));
    }

    @Test
    void averagePriceOfFirstBuyIsTheBuyPrice() {
        assertThat(PortfolioCalculator.averagePriceAfterBuy(0, BigDecimal.ZERO, 7, d("191.35")))
                .isEqualTo(d("191.3500"));
    }

    @Test
    void averagePriceKeepsFourDecimals() {
        // (1 × 10.00 + 2 × 10.01) / 3 = 10.00666… → 10.0067
        assertThat(PortfolioCalculator.averagePriceAfterBuy(1, d("10.00"), 2, d("10.01")))
                .isEqualTo(d("10.0067"));
    }

    @Test
    void averagePriceRejectsInvalidQuantities() {
        assertThatThrownBy(() -> PortfolioCalculator.averagePriceAfterBuy(1, d("10"), 0, d("10")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PortfolioCalculator.averagePriceAfterBuy(-1, d("10"), 1, d("10")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void holdingValidatesItsData() {
        assertThatThrownBy(() -> new Holding("AAPL", -1, d("10"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Holding(" ", 1, d("10"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Holding("AAPL", 1, d("-0.01"))).isInstanceOf(IllegalArgumentException.class);
    }
}
