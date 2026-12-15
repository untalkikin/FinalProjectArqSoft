package com.stockmarket.analyticsservice.analytics;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Resumen de actividad de un periodo {@code [from, to)}: totales de compras y ventas, ranking de símbolos y
 * contadores del MapReduce como evidencia del procesamiento.
 */
public record ActivitySummary(Instant from,
                              Instant to,
                              Totals buys,
                              Totals sells,
                              RankingCriterion rankedBy,
                              List<SymbolActivity> topSymbols,
                              Processing processing) {

    public record Totals(long operations, long quantity, BigDecimal amount) {
        static Totals of(TradeStats stats) {
            return new Totals(stats.operations(), stats.quantity(), stats.roundedAmount());
        }
    }

    public record SymbolActivity(int rank, String symbol, long operations, long quantity, BigDecimal amount) {
    }

    /**
     * @param inputRecords registros entregados al MapReduce (CSV + eventos)
     * @param csvRecords de ellos, cuántos vienen del CSV histórico
     * @param eventRecords de ellos, cuántos vienen de eventos en vivo
     * @param recordsInPeriod registros ejecutados dentro del periodo (los que emitieron pares en map)
     * @param mapOutputPairs pares emitidos por map (sumando los dos jobs)
     * @param distinctSymbols claves distintas que llegaron a reduce en el job por símbolo
     */
    public record Processing(String engine,
                             List<String> jobs,
                             long inputRecords,
                             long csvRecords,
                             long eventRecords,
                             long recordsInPeriod,
                             long mapOutputPairs,
                             long distinctSymbols) {
    }
}
