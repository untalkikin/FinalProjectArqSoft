package com.stockmarket.analyticsservice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stockmarket.analyticsservice.analytics.ActivitySummary;
import com.stockmarket.analyticsservice.analytics.ActivitySummaryCalculator;
import com.stockmarket.analyticsservice.analytics.RankingCriterion;
import com.stockmarket.analyticsservice.trades.TradeRecord;
import com.stockmarket.analyticsservice.trades.TradeSide;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Totales de compras/ventas, top 3 y filtros del periodo, con datos controlados. */
class ActivitySummaryCalculatorTest {

    private static final Instant FROM = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant IN = Instant.parse("2026-11-15T12:00:00Z");

    private final ActivitySummaryCalculator calculator = new ActivitySummaryCalculator();
    private int sequence;

    private TradeRecord trade(String symbol, TradeSide side, long qty, String price, String status, Instant at,
                              TradeRecord.Source source) {
        return new TradeRecord("o-" + (++sequence), null, symbol, side, qty, new BigDecimal(price), status, at, source);
    }

    private TradeRecord buy(String symbol, long qty, String price) {
        return trade(symbol, TradeSide.BUY, qty, price, "EXECUTED", IN, TradeRecord.Source.CSV_HISTORY);
    }

    private TradeRecord sell(String symbol, long qty, String price) {
        return trade(symbol, TradeSide.SELL, qty, price, "EXECUTED", IN, TradeRecord.Source.LIVE_EVENT);
    }

    private ActivitySummary summarize(List<TradeRecord> trades) {
        return calculator.calculate(trades, FROM, TO, RankingCriterion.OPERATIONS, 3);
    }

    @Test
    void totalsOfBuysAndSells() {
        ActivitySummary summary = summarize(List.of(
                buy("AAPL", 10, "150.00"), buy("MSFT", 2, "400.10"), sell("AAPL", 4, "155.555")));

        assertEquals(2, summary.buys().operations());
        assertEquals(12, summary.buys().quantity());
        assertEquals(new BigDecimal("2300.20"), summary.buys().amount());
        assertEquals(1, summary.sells().operations());
        assertEquals(4, summary.sells().quantity());
        assertEquals(new BigDecimal("622.22"), summary.sells().amount()); // 622.22 redondeado HALF_UP
    }

    @Test
    void topThreeSymbolsByNumberOfOperations() {
        ActivitySummary summary = summarize(List.of(
                buy("AAPL", 1, "1"), buy("AAPL", 1, "1"), sell("AAPL", 1, "1"),
                buy("TSLA", 100, "1"),
                buy("MSFT", 1, "1"), sell("MSFT", 1, "1"),
                buy("NVDA", 5, "1"), sell("NVDA", 5, "1")));

        List<ActivitySummary.SymbolActivity> top = summary.topSymbols();
        assertEquals(3, top.size());
        assertEquals("AAPL", top.get(0).symbol());
        assertEquals(3, top.get(0).operations());
        assertEquals(1, top.get(0).rank());
        // MSFT y NVDA empatan en operaciones (2): desempata la cantidad (NVDA 10 > MSFT 2).
        assertEquals("NVDA", top.get(1).symbol());
        assertEquals("MSFT", top.get(2).symbol());
        assertEquals(3, top.get(2).rank());
    }

    @Test
    void rankingCanUseQuantityOrAmount() {
        List<TradeRecord> trades = List.of(buy("AAPL", 1, "500"), buy("AAPL", 1, "500"), buy("TSLA", 50, "2"));

        assertEquals("TSLA", calculator.calculate(trades, FROM, TO, RankingCriterion.QUANTITY, 3)
                .topSymbols().get(0).symbol());
        assertEquals("AAPL", calculator.calculate(trades, FROM, TO, RankingCriterion.AMOUNT, 3)
                .topSymbols().get(0).symbol());
    }

    @Test
    void fullTieIsBrokenAlphabetically() {
        ActivitySummary summary = summarize(List.of(buy("MSFT", 1, "1"), buy("AAPL", 1, "1")));

        assertEquals(List.of("AAPL", "MSFT"), summary.topSymbols().stream()
                .map(ActivitySummary.SymbolActivity::symbol).toList());
    }

    @Test
    void ignoresNonExecutedOrdersAndTradesOutsideThePeriod() {
        ActivitySummary summary = summarize(List.of(
                buy("AAPL", 10, "1"),
                trade("AAPL", TradeSide.BUY, 99, "1", "PENDING", IN, TradeRecord.Source.CSV_HISTORY),
                trade("AAPL", TradeSide.SELL, 99, "1", "CANCELLED", IN, TradeRecord.Source.CSV_HISTORY),
                trade("AAPL", TradeSide.BUY, 99, "1", "EXECUTED", FROM.minusSeconds(1), TradeRecord.Source.CSV_HISTORY),
                trade("AAPL", TradeSide.BUY, 99, "1", "EXECUTED", TO, TradeRecord.Source.CSV_HISTORY), // 'to' excluido
                trade("AAPL", TradeSide.BUY, 1, "1", "EXECUTED", FROM, TradeRecord.Source.CSV_HISTORY))); // 'from' incluido

        assertEquals(2, summary.buys().operations());
        assertEquals(11, summary.buys().quantity());
        assertEquals(0, summary.sells().operations());
        assertEquals(6, summary.processing().inputRecords());
        assertEquals(2, summary.processing().recordsInPeriod());
    }

    @Test
    void emptyPeriodReturnsZerosAndEmptyRanking() {
        ActivitySummary summary = summarize(List.of());

        assertEquals(0, summary.buys().operations());
        assertEquals(new BigDecimal("0.00"), summary.sells().amount());
        assertTrue(summary.topSymbols().isEmpty());
    }

    @Test
    void processingCountersShowTheMapReduceWork() {
        ActivitySummary summary = summarize(List.of(buy("AAPL", 1, "1"), buy("MSFT", 1, "1"), sell("AAPL", 1, "1")));

        ActivitySummary.Processing p = summary.processing();
        assertEquals(3, p.inputRecords());
        assertEquals(2, p.csvRecords());
        assertEquals(1, p.eventRecords());
        assertEquals(6, p.mapOutputPairs()); // 3 registros × 2 jobs
        assertEquals(2, p.distinctSymbols());
        assertEquals(List.of("totales-por-lado", "volumen-por-simbolo"), p.jobs());
    }

    @Test
    void invalidArgumentsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> calculator.calculate(List.of(), TO, FROM, RankingCriterion.OPERATIONS, 3));
        assertThrows(IllegalArgumentException.class,
                () -> calculator.calculate(List.of(), FROM, TO, RankingCriterion.OPERATIONS, 0));
    }
}
