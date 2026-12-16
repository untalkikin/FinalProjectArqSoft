package com.stockmarket.analyticsservice.analytics;

import java.time.Instant;
import java.util.List;

/** Cuerpo de {@code GET /api/v1/analytics/summary}. */
public record SummaryResponse(Period period,
                              Totals totals,
                              String rankedBy,
                              List<ActivitySummary.SymbolActivity> topSymbols,
                              Processing processing) {

    public record Period(Instant from, Instant to) {
    }

    public record Totals(ActivitySummary.Totals buys, ActivitySummary.Totals sells) {
    }

    /** Evidencia de reutilización del CSV y del MapReduce. */
    public record Processing(ActivitySummary.Processing mapReduce, TradeHistoryCsvSource.CsvStatus csv) {
    }

    static SummaryResponse of(ActivitySummary summary, TradeHistoryCsvSource.CsvStatus csv) {
        return new SummaryResponse(
                new Period(summary.from(), summary.to()),
                new Totals(summary.buys(), summary.sells()),
                summary.rankedBy().name(),
                summary.topSymbols(),
                new Processing(summary.processing(), csv));
    }
}
