package com.stockmarket.analyticsservice.analytics;

import com.stockmarket.analyticsservice.error.InvalidRequestException;
import com.stockmarket.analyticsservice.trades.TradeRecord;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/** Une las dos fuentes (CSV histórico + eventos recibidos) y ejecuta el MapReduce del resumen. */
@Service
public class AnalyticsService {

    public static final int DEFAULT_TOP = 3;
    public static final int MAX_TOP = 10;

    private final TradeHistoryCsvSource csv;
    private final TradeEventRepository events;
    private final ActivitySummaryCalculator calculator;
    private final AnalyticsProperties props;
    private final Clock clock;

    public AnalyticsService(TradeHistoryCsvSource csv, TradeEventRepository events,
                            ActivitySummaryCalculator calculator, AnalyticsProperties props, Clock clock) {
        this.csv = csv;
        this.events = events;
        this.calculator = calculator;
        this.props = props;
        this.clock = clock;
    }

    public SummaryResponse summary(Instant from, Instant to, String rankBy, Integer top) {
        Instant end = to != null ? to : clock.instant();
        Instant start = from != null ? from : end.minus(Duration.ofDays(props.defaultPeriodDays()));
        int topN = top != null ? top : DEFAULT_TOP;

        List<InvalidRequestException.Error> errors = new ArrayList<>();
        if (!start.isBefore(end)) {
            errors.add(new InvalidRequestException.Error("from", "debe ser anterior a 'to'"));
        } else if (Duration.between(start, end).compareTo(Duration.ofDays(props.maxPeriodDays())) > 0) {
            errors.add(new InvalidRequestException.Error("to",
                    "el periodo no puede superar " + props.maxPeriodDays() + " días"));
        }
        if (topN < 1 || topN > MAX_TOP) {
            errors.add(new InvalidRequestException.Error("top", "debe estar entre 1 y " + MAX_TOP));
        }
        RankingCriterion criterion = RankingCriterion.parse(rankBy).orElse(null);
        if (criterion == null) {
            errors.add(new InvalidRequestException.Error("rankBy", "valores admitidos: operations, quantity, amount"));
        }
        if (!errors.isEmpty()) {
            throw new InvalidRequestException(errors);
        }

        List<TradeRecord> input = new ArrayList<>(csv.recordsBetween(start, end));
        input.addAll(events.findExecutedBetween(start, end));
        ActivitySummary summary = calculator.calculate(input, start, end, criterion, topN);
        return SummaryResponse.of(summary, csv.status());
    }
}
