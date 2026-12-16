package com.stockmarket.analyticsservice.analytics;

import com.stockmarket.analyticsservice.mapreduce.MapReduceEngine;
import com.stockmarket.analyticsservice.mapreduce.MapReduceJob;
import com.stockmarket.analyticsservice.mapreduce.MapReduceResult;
import com.stockmarket.analyticsservice.trades.TradeRecord;
import com.stockmarket.analyticsservice.trades.TradeSide;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Calcula el resumen de actividad con dos trabajos MapReduce sobre las mismas entradas:
 * <ul>
 *   <li>{@link SideTotalsJob}: clave = lado (BUY/SELL) → total de compras y de ventas del periodo.</li>
 *   <li>{@link SymbolVolumeJob}: clave = símbolo → operaciones, acciones e importe por símbolo; de ahí sale el
 *       top N.</li>
 * </ul>
 * En los dos, la fase map descarta las órdenes no ejecutadas y las que están fuera de {@code [from, to)}.
 * Clase pura (sin Spring ni base de datos).
 */
public final class ActivitySummaryCalculator {

    public static final String ENGINE = "MapReduce (map → shuffle → reduce, en memoria)";

    public ActivitySummary calculate(Collection<TradeRecord> trades, Instant from, Instant to,
                                     RankingCriterion criterion, int topN) {
        Objects.requireNonNull(trades, "trades");
        Objects.requireNonNull(criterion, "criterion");
        if (!from.isBefore(to)) {
            throw new IllegalArgumentException("'from' debe ser anterior a 'to'");
        }
        if (topN < 1) {
            throw new IllegalArgumentException("topN debe ser al menos 1");
        }

        MapReduceResult<TradeSide, TradeStats> bySide = MapReduceEngine.run(new SideTotalsJob(from, to), trades);
        MapReduceResult<String, TradeStats> bySymbol = MapReduceEngine.run(new SymbolVolumeJob(from, to), trades);

        AtomicInteger rank = new AtomicInteger();
        List<ActivitySummary.SymbolActivity> top = bySymbol.output().entrySet().stream()
                .sorted(criterion.comparator())
                .limit(topN)
                .map(e -> new ActivitySummary.SymbolActivity(rank.incrementAndGet(), e.getKey(),
                        e.getValue().operations(), e.getValue().quantity(), e.getValue().roundedAmount()))
                .toList();

        long csv = trades.stream().filter(t -> t.source() == TradeRecord.Source.CSV_HISTORY).count();
        long inPeriod = bySide.counters().mapOutputPairs(); // SideTotalsJob emite un par por registro válido
        ActivitySummary.Processing processing = new ActivitySummary.Processing(
                ENGINE,
                List.of(SideTotalsJob.NAME, SymbolVolumeJob.NAME),
                trades.size(),
                csv,
                trades.size() - csv,
                inPeriod,
                bySide.counters().mapOutputPairs() + bySymbol.counters().mapOutputPairs(),
                bySymbol.counters().reduceGroups());

        return new ActivitySummary(from, to,
                ActivitySummary.Totals.of(bySide.output().getOrDefault(TradeSide.BUY, TradeStats.ZERO)),
                ActivitySummary.Totals.of(bySide.output().getOrDefault(TradeSide.SELL, TradeStats.ZERO)),
                criterion, top, processing);
    }

    private static boolean applies(TradeRecord trade, Instant from, Instant to) {
        return trade.isExecuted() && !trade.executedAt().isBefore(from) && trade.executedAt().isBefore(to);
    }

    private static TradeStats sum(List<TradeStats> values) {
        TradeStats total = TradeStats.ZERO;
        for (TradeStats value : values) {
            total = total.plus(value);
        }
        return total;
    }

    /** Total de compras y ventas: (lado, stats). */
    static final class SideTotalsJob implements MapReduceJob<TradeRecord, TradeSide, TradeStats, TradeStats> {
        static final String NAME = "totales-por-lado";
        private final Instant from;
        private final Instant to;

        SideTotalsJob(Instant from, Instant to) {
            this.from = from;
            this.to = to;
        }

        @Override
        public void map(TradeRecord trade, Emitter<TradeSide, TradeStats> emitter) {
            if (applies(trade, from, to)) {
                emitter.emit(trade.side(), TradeStats.of(trade));
            }
        }

        @Override
        public TradeStats reduce(TradeSide side, List<TradeStats> values) {
            return sum(values);
        }
    }

    /** Volumen por símbolo: (símbolo, stats). Equivale al "conteo por acción" del proyecto intermedio. */
    static final class SymbolVolumeJob implements MapReduceJob<TradeRecord, String, TradeStats, TradeStats> {
        static final String NAME = "volumen-por-simbolo";
        private final Instant from;
        private final Instant to;

        SymbolVolumeJob(Instant from, Instant to) {
            this.from = from;
            this.to = to;
        }

        @Override
        public void map(TradeRecord trade, Emitter<String, TradeStats> emitter) {
            if (applies(trade, from, to)) {
                emitter.emit(trade.symbol(), TradeStats.of(trade));
            }
        }

        @Override
        public TradeStats reduce(String symbol, List<TradeStats> values) {
            return sum(values);
        }
    }
}
